package com.homestream;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class DlnaServer {
    private static final String TAG = "HomeStream";
    private static final String SSDP_GROUP = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final int MAX_HEADER_BYTES = 32 * 1024;
    private static final int MAX_BODY_BYTES = 256 * 1024;
    private static final long SSDP_MAX_AGE_SECONDS = 1800;
    private static final String DEVICE_TYPE = "urn:schemas-upnp-org:device:MediaServer:1";
    private static final String CONTENT_DIRECTORY_TYPE =
            "urn:schemas-upnp-org:service:ContentDirectory:1";
    private static final String CONNECTION_MANAGER_TYPE =
            "urn:schemas-upnp-org:service:ConnectionManager:1";
    private static final String CONTENT_DIRECTORY_ID =
            "urn:upnp-org:serviceId:ContentDirectory";
    private static final String CONNECTION_MANAGER_ID =
            "urn:upnp-org:serviceId:ConnectionManager";
    private static final String SERVER_HEADER = "Android/1.0 UPnP/1.0 HomeStream/1.0";
    private static final String DLNA_FEATURES =
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000";

    private static final String[] DOCUMENT_COLUMNS = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
    };

    private static final Map<String, String> MIME_BY_EXTENSION = createMimeTypes();
    private static final Set<String> SOAP_ARGUMENTS = new HashSet<>();

    static {
        Collections.addAll(SOAP_ARGUMENTS,
                "ObjectID", "BrowseFlag", "Filter", "StartingIndex", "RequestedCount",
                "SortCriteria", "ConnectionID", "InstanceID", "ProtocolInfo");
    }

    private final Context context;
    private final ContentResolver resolver;
    private final List<Uri> treeUris = new ArrayList<>();
    private final ConcurrentMap<String, MediaObject> objects = new ConcurrentHashMap<>();
    private final ConcurrentMap<Integer, byte[]> iconCache = new ConcurrentHashMap<>();
    private final Set<Socket> activeClients = ConcurrentHashMap.newKeySet();
    private final String uuid;
    private static final ThreadLocal<String> CLIENT = new ThreadLocal<>();

    private volatile boolean running;
    private volatile String address;
    private volatile int port;
    private volatile NetworkInterface networkInterface;
    private ServerSocket httpSocket;
    private MulticastSocket ssdpSocket;
    private ExecutorService clients;
    private ScheduledExecutorService announcements;
    private Thread httpThread;
    private Thread ssdpThread;

    DlnaServer(Context context, Set<String> roots) {
        this.context = context.getApplicationContext();
        this.resolver = this.context.getContentResolver();
        for (String root : roots) {
            try {
                Uri uri = Uri.parse(root);
                if ("content".equals(uri.getScheme()) && DocumentsContract.isTreeUri(uri)) {
                    treeUris.add(uri);
                }
            } catch (RuntimeException ignored) {
                // Ignore stale or malformed selections; start() reports if none remain usable.
            }
        }
        this.uuid = loadUuid();
    }

    synchronized void start() throws IOException {
        if (running) {
            return;
        }
        long startedAt = SystemClock.elapsedRealtime();
        ServerStats.reset();

        long phaseStartedAt = SystemClock.elapsedRealtime();
        List<MediaObject> rootObjects = loadRootObjects();
        android.util.Log.d(TAG, "start phase=load_roots durationMs="
                + (SystemClock.elapsedRealtime() - phaseStartedAt));
        if (rootObjects.isEmpty()) {
            throw new IOException("No selected folders are accessible. Re-add a folder and try again.");
        }

        phaseStartedAt = SystemClock.elapsedRealtime();
        NetworkRoute route = findNetworkRoute();
        android.util.Log.d(TAG, "start phase=find_network durationMs="
                + (SystemClock.elapsedRealtime() - phaseStartedAt));
        address = route.address.getHostAddress();
        networkInterface = route.networkInterface;
        for (MediaObject root : rootObjects) {
            objects.put(root.id, root);
        }

        ServerSocket httpListener = new ServerSocket();
        MulticastSocket multicast = null;
        try {
            phaseStartedAt = SystemClock.elapsedRealtime();
            httpListener.setReuseAddress(true);
            httpListener.bind(new InetSocketAddress(0));
            port = httpListener.getLocalPort();

            multicast = new MulticastSocket(null);
            multicast.setReuseAddress(true);
            multicast.bind(new InetSocketAddress(SSDP_PORT));
            multicast.setNetworkInterface(networkInterface);
            multicast.setTimeToLive(2);
            multicast.joinGroup(new InetSocketAddress(
                    InetAddress.getByName(SSDP_GROUP), SSDP_PORT), networkInterface);
            android.util.Log.d(TAG, "start phase=bind_and_join durationMs="
                    + (SystemClock.elapsedRealtime() - phaseStartedAt));

            httpSocket = httpListener;
            ssdpSocket = multicast;
            clients = Executors.newFixedThreadPool(4);
            announcements = Executors.newSingleThreadScheduledExecutor();
            running = true;

            httpThread = new Thread(this::acceptLoop, "HomeStream-HTTP");
            httpThread.setDaemon(true);
            httpThread.start();

            ssdpThread = new Thread(this::ssdpLoop, "HomeStream-SSDP");
            ssdpThread.setDaemon(true);
            ssdpThread.start();

            phaseStartedAt = SystemClock.elapsedRealtime();
            sendAlive();
            announcements.scheduleWithFixedDelay(this::sendAlive, 15, 15, TimeUnit.MINUTES);
            android.util.Log.d(TAG, "start phase=advertise durationMs="
                    + (SystemClock.elapsedRealtime() - phaseStartedAt));
            android.util.Log.i(TAG, "start complete serverMs="
                    + (SystemClock.elapsedRealtime() - startedAt));
        } catch (IOException | RuntimeException exception) {
            closeQuietly(httpListener);
            if (multicast != null) {
                multicast.close();
            }
            httpSocket = null;
            ssdpSocket = null;
            port = 0;
            throw exception;
        }
    }

    synchronized void stop() {
        if (!running && httpSocket == null && ssdpSocket == null) {
            return;
        }

        long stoppedAt = SystemClock.elapsedRealtime();
        running = false;
        if (announcements != null) {
            announcements.shutdownNow();
            announcements = null;
        }
        closeQuietly(httpSocket);
        httpSocket = null;

        long phaseStartedAt = SystemClock.elapsedRealtime();
        for (Socket client : activeClients) {
            closeQuietly(client);
        }
        activeClients.clear();
        android.util.Log.d(TAG, "stop phase=close_clients durationMs="
                + (SystemClock.elapsedRealtime() - phaseStartedAt));

        if (ssdpSocket != null) {
            phaseStartedAt = SystemClock.elapsedRealtime();
            sendByebye();
            android.util.Log.d(TAG, "stop phase=send_byebye durationMs="
                    + (SystemClock.elapsedRealtime() - phaseStartedAt));
            ssdpSocket.close();
            ssdpSocket = null;
        }
        if (clients != null) {
            clients.shutdownNow();
            clients = null;
        }
        objects.clear();
        port = 0;
        android.util.Log.i(TAG, "stop complete serverMs="
                + (SystemClock.elapsedRealtime() - stoppedAt));
    }

    boolean isRunning() {
        return running;
    }

    String getAddress() {
        return address == null ? "" : address;
    }

    int getPort() {
        return port;
    }

    private String loadUuid() {
        SharedPreferences preferences = AppPrefs.preferences(context);
        String value = preferences.getString(AppPrefs.SERVER_UUID, null);
        if (value == null || value.trim().isEmpty()) {
            value = UUID.randomUUID().toString();
            preferences.edit().putString(AppPrefs.SERVER_UUID, value).apply();
        }
        return "uuid:" + value;
    }

    private NetworkRoute findNetworkRoute() throws IOException {
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        NetworkRoute best = null;
        int bestPriority = Integer.MAX_VALUE;
        while (interfaces != null && interfaces.hasMoreElements()) {
            NetworkInterface candidate = interfaces.nextElement();
            try {
                if (!candidate.isUp() || candidate.isLoopback() || candidate.isVirtual()) {
                    continue;
                }
                String name = candidate.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("lo") || name.contains("tun") || name.contains("p2p")
                        || name.contains("dummy")) {
                    continue;
                }

                int priority = interfacePriority(name);
                for (InetAddress candidateAddress : Collections.list(candidate.getInetAddresses())) {
                    if (!(candidateAddress instanceof Inet4Address)
                            || candidateAddress.isLoopbackAddress()
                            || candidateAddress.isLinkLocalAddress()) {
                        continue;
                    }
                    if (best == null || priority < bestPriority) {
                        best = new NetworkRoute(candidate, candidateAddress);
                        bestPriority = priority;
                    }
                }
            } catch (SocketException ignored) {
                // An interface can disappear while Wi-Fi is changing state.
            }
        }

        if (best == null) {
            throw new IOException("No local network address found. Connect to Wi-Fi and try again.");
        }
        return best;
    }

    private int interfacePriority(String name) {
        if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("wl")) {
            return 0;
        }
        if (name.startsWith("eth") || name.startsWith("en")) {
            return 1;
        }
        return 2;
    }

    private List<MediaObject> loadRootObjects() throws IOException {
        List<MediaObject> result = new ArrayList<>();
        for (Uri treeUri : treeUris) {
            try {
                String documentId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId);
                DocumentData data = queryDocument(documentUri);
                if (data == null || !data.directory) {
                    continue;
                }
                result.add(createObject(treeUri, documentUri, data, "0"));
            } catch (IOException | SecurityException | IllegalArgumentException exception) {
                // A folder grant may have been revoked outside the app.
            }
        }
        result.sort(Comparator.comparing(item -> item.name.toLowerCase(Locale.ROOT)));
        return result;
    }

    private List<MediaObject> listChildren(String objectId) throws IOException, UpnpFault {
        if ("0".equals(objectId)) {
            List<MediaObject> roots = loadRootObjects();
            for (MediaObject root : roots) {
                objects.put(root.id, root);
            }
            return roots;
        }

        MediaObject parent = objects.get(objectId);
        if (parent == null) {
            throw new UpnpFault(701, "No such object");
        }
        if (!parent.directory) {
            return Collections.emptyList();
        }

        List<MediaObject> result = new ArrayList<>();
        String parentDocumentId = DocumentsContract.getDocumentId(parent.documentUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                parent.treeUri, parentDocumentId);
        try (Cursor cursor = resolver.query(childrenUri, DOCUMENT_COLUMNS, null, null, null)) {
            if (cursor == null) {
                return result;
            }
            int idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int typeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
            int sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
            int modifiedColumn =
                    cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);

            while (cursor.moveToNext()) {
                if (idColumn < 0 || cursor.isNull(idColumn)) {
                    continue;
                }
                String childDocumentId = cursor.getString(idColumn);
                String childName = nameColumn < 0 || cursor.isNull(nameColumn)
                        ? childDocumentId : cursor.getString(nameColumn);
                String providerMime = typeColumn < 0 || cursor.isNull(typeColumn)
                        ? null : cursor.getString(typeColumn);
                boolean directory = DocumentsContract.Document.MIME_TYPE_DIR.equals(providerMime);
                String mimeType = directory ? null : mediaMimeType(childName, providerMime);
                if (!directory && mimeType == null) {
                    continue;
                }

                long size = sizeColumn < 0 || cursor.isNull(sizeColumn)
                        ? -1 : cursor.getLong(sizeColumn);
                long modified = modifiedColumn < 0 || cursor.isNull(modifiedColumn)
                        ? 0 : cursor.getLong(modifiedColumn);
                Uri childUri = DocumentsContract.buildDocumentUriUsingTree(
                        parent.treeUri, childDocumentId);
                DocumentData data = new DocumentData(childName, providerMime,
                        mimeType, directory, size, modified);
                MediaObject child = createObject(parent.treeUri, childUri, data, objectId);
                objects.put(child.id, child);
                result.add(child);
            }
        } catch (SecurityException exception) {
            throw new IOException("Folder access was revoked. Re-add the shared folder.", exception);
        }

        result.sort((left, right) -> {
            if (left.directory != right.directory) {
                return left.directory ? -1 : 1;
            }
            return left.name.compareToIgnoreCase(right.name);
        });
        return result;
    }

    private DocumentData queryDocument(Uri documentUri) throws IOException {
        try (Cursor cursor = resolver.query(documentUri, DOCUMENT_COLUMNS, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) {
                return null;
            }
            int nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int typeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
            int sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
            int modifiedColumn =
                    cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
            String name = nameColumn < 0 || cursor.isNull(nameColumn)
                    ? "Shared folder" : cursor.getString(nameColumn);
            String providerMime = typeColumn < 0 || cursor.isNull(typeColumn)
                    ? null : cursor.getString(typeColumn);
            boolean directory = DocumentsContract.Document.MIME_TYPE_DIR.equals(providerMime);
            long size = sizeColumn < 0 || cursor.isNull(sizeColumn)
                    ? -1 : cursor.getLong(sizeColumn);
            long modified = modifiedColumn < 0 || cursor.isNull(modifiedColumn)
                    ? 0 : cursor.getLong(modifiedColumn);
            return new DocumentData(name, providerMime,
                    directory ? null : mediaMimeType(name, providerMime),
                    directory, size, modified);
        } catch (SecurityException exception) {
            throw new IOException("A selected folder is no longer accessible.", exception);
        }
    }

    private MediaObject createObject(Uri treeUri, Uri documentUri, DocumentData data,
                                     String parentId) {
        String prefix = data.directory ? "d_" : "m_";
        String encodedUri = Base64.encodeToString(documentUri.toString()
                        .getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        String id = prefix + encodedUri;
        return new MediaObject(id, parentId, treeUri, documentUri, data.name,
                data.mimeType, data.size, data.modified, data.directory);
    }

    private String mediaMimeType(String name, String providerMime) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String mapped = MIME_BY_EXTENSION.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (mapped != null) {
                return mapped;
            }
        }
        if (providerMime != null && (providerMime.startsWith("video/")
                || providerMime.startsWith("audio/") || providerMime.startsWith("image/"))) {
            return providerMime;
        }
        return null;
    }

    private static Map<String, String> createMimeTypes() {
        Map<String, String> types = new HashMap<>();
        addExtensions(types, "video/mp4", "mp4", "m4v");
        addExtensions(types, "video/x-matroska", "mkv");
        addExtensions(types, "video/x-msvideo", "avi");
        addExtensions(types, "video/quicktime", "mov");
        addExtensions(types, "video/webm", "webm");
        addExtensions(types, "video/mp2t", "ts", "m2ts", "mts");
        addExtensions(types, "video/x-ms-wmv", "wmv");
        addExtensions(types, "video/mpeg", "mpeg", "mpg", "mpe");
        addExtensions(types, "audio/mpeg", "mp3");
        addExtensions(types, "audio/mp4", "m4a", "m4b");
        addExtensions(types, "audio/aac", "aac");
        addExtensions(types, "audio/flac", "flac");
        addExtensions(types, "audio/wav", "wav");
        addExtensions(types, "audio/ogg", "ogg", "oga", "opus");
        addExtensions(types, "audio/x-ms-wma", "wma");
        addExtensions(types, "image/jpeg", "jpg", "jpeg");
        addExtensions(types, "image/png", "png");
        addExtensions(types, "image/gif", "gif");
        addExtensions(types, "image/webp", "webp");
        addExtensions(types, "image/heic", "heic");
        return Collections.unmodifiableMap(types);
    }

    private static void addExtensions(Map<String, String> types, String mime, String... extensions) {
        for (String extension : extensions) {
            types.put(extension, mime);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = httpSocket.accept();
                client.setSoTimeout(30_000);
                client.setTcpNoDelay(true);
                ExecutorService pool = clients;
                if (pool != null) {
                    activeClients.add(client);
                    if (!running) {
                        activeClients.remove(client);
                        closeQuietly(client);
                        continue;
                    }
                    try {
                        pool.execute(() -> handleClient(client));
                    } catch (RejectedExecutionException exception) {
                        activeClients.remove(client);
                        closeQuietly(client);
                    }
                } else {
                    closeQuietly(client);
                }
            } catch (SocketException exception) {
                if (running) {
                    android.util.Log.w(TAG, "HTTP listener stopped unexpectedly", exception);
                }
                return;
            } catch (IOException exception) {
                if (running) {
                    android.util.Log.w(TAG, "HTTP accept failed", exception);
                }
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client;
             InputStream input = new BufferedInputStream(socket.getInputStream());
             OutputStream output = new BufferedOutputStream(socket.getOutputStream())) {
            String clientAddress = socket.getInetAddress() == null ? "" : socket.getInetAddress().getHostAddress();
            CLIENT.set(clientAddress);
            ServerStats.seen(clientAddress);
            String requestLine = readLine(input, MAX_HEADER_BYTES);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] requestParts = requestLine.split(" ", 3);
            if (requestParts.length < 2) {
                sendText(output, 400, "Bad Request", "text/plain; charset=utf-8",
                        "Malformed request.", Collections.emptyMap(), false);
                return;
            }

            String method = requestParts[0].toUpperCase(Locale.ROOT);
            String requestTarget = requestParts[1];
            Map<String, String> headers = readHeaders(input);
            int contentLength = parseContentLength(headers.get("content-length"));
            if (contentLength > MAX_BODY_BYTES) {
                sendText(output, 413, "Payload Too Large", "text/plain; charset=utf-8",
                        "Request body is too large.", Collections.emptyMap(), false);
                return;
            }
            byte[] body = contentLength == 0 ? new byte[0] : readBytes(input, contentLength);
            dispatch(method, requestTarget, headers, body, output);
        } catch (SocketTimeoutException ignored) {
            // Drop clients that stop sending request headers or media.
        } catch (IOException exception) {
            if (running) {
                android.util.Log.d(TAG, "Client disconnected", exception);
            }
        } catch (Exception exception) {
            if (running) {
                android.util.Log.w(TAG, "Request failed", exception);
            }
        } finally {
            activeClients.remove(client);
            CLIENT.remove();
        }
    }

    private void dispatch(String method, String target, Map<String, String> headers,
                          byte[] body, OutputStream output) throws Exception {
        URI uri;
        try {
            uri = URI.create(target);
        } catch (IllegalArgumentException exception) {
            sendText(output, 400, "Bad Request", "text/plain; charset=utf-8",
                    "Invalid request path.", Collections.emptyMap(), false);
            return;
        }

        String path = uri.getPath();
        boolean headOnly = "HEAD".equals(method);
        if ("GET".equals(method) || headOnly) {
            int iconSize = iconSizeForPath(path);
            if ("/".equals(path)) {
                sendText(output, 200, "OK", "text/plain; charset=utf-8",
                        "HomeStream is ready. In VLC, open Browse > Local Network.",
                        Collections.emptyMap(), headOnly);
            } else if ("/device.xml".equals(path) || "/rootDesc.xml".equals(path)
                    || "/description.xml".equals(path)) {
                sendText(output, 200, "OK", "text/xml; charset=utf-8",
                        deviceDescription(), Collections.emptyMap(), headOnly);
            } else if ("/contentdirectory.xml".equals(path)) {
                sendText(output, 200, "OK", "text/xml; charset=utf-8",
                        contentDirectoryDescription(), Collections.emptyMap(), headOnly);
            } else if ("/connectionmanager.xml".equals(path)) {
                sendText(output, 200, "OK", "text/xml; charset=utf-8",
                        connectionManagerDescription(), Collections.emptyMap(), headOnly);
            } else if (iconSize > 0) {
                sendBytes(output, 200, "OK", "image/png", deviceIcon(iconSize), headOnly);
            } else if (path != null && path.startsWith("/media/")) {
                serveMedia(path.substring("/media/".length()), headers.get("range"),
                        output, headOnly);
            } else {
                sendText(output, 404, "Not Found", "text/plain; charset=utf-8",
                        "Not found.", Collections.emptyMap(), headOnly);
            }
            return;
        }

        if ("POST".equals(method) && "/upnp/control/contentdirectory".equals(path)) {
            handleContentDirectory(headers, body, output);
            return;
        }
        if ("POST".equals(method) && "/upnp/control/connectionmanager".equals(path)) {
            handleConnectionManager(headers, body, output);
            return;
        }
        if (("SUBSCRIBE".equals(method) || "UNSUBSCRIBE".equals(method))
                && ("/upnp/event/contentdirectory".equals(path)
                || "/upnp/event/connectionmanager".equals(path))) {
            handleEventSubscription(method, headers, output);
            return;
        }
        if ("OPTIONS".equals(method)) {
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("Allow", "GET, HEAD, POST, SUBSCRIBE, UNSUBSCRIBE, OPTIONS");
            sendText(output, 200, "OK", "text/plain; charset=utf-8", "",
                    extra, false);
            return;
        }

        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("Allow", "GET, HEAD, POST, SUBSCRIBE, UNSUBSCRIBE, OPTIONS");
        sendText(output, 405, "Method Not Allowed", "text/plain; charset=utf-8",
                "Method not allowed.", extra, false);
    }

    private void handleContentDirectory(Map<String, String> headers, byte[] body,
                                        OutputStream output) throws IOException {
        try {
            SoapRequest request = parseSoap(body);
            String action = actionFromHeader(headers.get("soapaction"));
            if (action.isEmpty()) {
                action = request.action;
            }
            if ("Browse".equals(action)) {
                Map<String, String> result = browse(request.arguments);
                sendSoapResponse(output, CONTENT_DIRECTORY_TYPE, "Browse", result);
            } else if ("GetSearchCapabilities".equals(action)) {
                sendSoapResponse(output, CONTENT_DIRECTORY_TYPE, action,
                        singleton("SearchCaps", ""));
            } else if ("GetSortCapabilities".equals(action)) {
                sendSoapResponse(output, CONTENT_DIRECTORY_TYPE, action,
                        singleton("SortCaps", ""));
            } else if ("GetSystemUpdateID".equals(action)) {
                sendSoapResponse(output, CONTENT_DIRECTORY_TYPE, action,
                        singleton("Id", "1"));
            } else {
                throw new UpnpFault(401, "Invalid Action");
            }
        } catch (UpnpFault fault) {
            sendSoapFault(output, fault.code, fault.getMessage());
        } catch (Exception exception) {
            android.util.Log.w(TAG, "ContentDirectory action failed", exception);
            sendSoapFault(output, 501, "Action Failed");
        }
    }

    private void handleConnectionManager(Map<String, String> headers, byte[] body,
                                         OutputStream output) throws IOException {
        try {
            SoapRequest request = parseSoap(body);
            String action = actionFromHeader(headers.get("soapaction"));
            if (action.isEmpty()) {
                action = request.action;
            }
            if ("GetProtocolInfo".equals(action)) {
                Map<String, String> values = new LinkedHashMap<>();
                values.put("Source", supportedProtocols());
                values.put("Sink", "");
                sendSoapResponse(output, CONNECTION_MANAGER_TYPE, action, values);
            } else if ("GetCurrentConnectionIDs".equals(action)) {
                sendSoapResponse(output, CONNECTION_MANAGER_TYPE, action,
                        singleton("ConnectionIDs", ""));
            } else if ("GetCurrentConnectionInfo".equals(action)) {
                Map<String, String> values = new LinkedHashMap<>();
                values.put("RcsID", "-1");
                values.put("AVTransportID", "-1");
                values.put("ProtocolInfo", "");
                values.put("PeerConnectionManager", "");
                values.put("PeerConnectionID", "-1");
                values.put("Direction", "Output");
                values.put("Status", "OK");
                sendSoapResponse(output, CONNECTION_MANAGER_TYPE, action, values);
            } else {
                throw new UpnpFault(401, "Invalid Action");
            }
        } catch (UpnpFault fault) {
            sendSoapFault(output, fault.code, fault.getMessage());
        } catch (Exception exception) {
            android.util.Log.w(TAG, "ConnectionManager action failed", exception);
            sendSoapFault(output, 501, "Action Failed");
        }
    }

    private Map<String, String> browse(Map<String, String> arguments)
            throws IOException, UpnpFault {
        String objectId = arguments.getOrDefault("ObjectID", "0");
        String browseFlag = arguments.getOrDefault("BrowseFlag", "BrowseDirectChildren");
        List<MediaObject> matches;
        if ("BrowseMetadata".equals(browseFlag)) {
            matches = Collections.singletonList(metadataObject(objectId));
        } else if ("BrowseDirectChildren".equals(browseFlag)) {
            matches = listChildren(objectId);
        } else {
            throw new UpnpFault(402, "Invalid Args");
        }

        int totalMatches = matches.size();
        int start = parseNonNegative(arguments.get("StartingIndex"), 0);
        int requested = parseNonNegative(arguments.get("RequestedCount"), 0);
        int fromIndex = Math.min(start, totalMatches);
        int toIndex = requested <= 0
                ? totalMatches : Math.min(totalMatches, fromIndex + requested);

        StringBuilder didl = new StringBuilder();
        didl.append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"")
                .append(" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"")
                .append(" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">");
        for (int i = fromIndex; i < toIndex; i++) {
            appendDIDLObject(didl, matches.get(i));
        }
        didl.append("</DIDL-Lite>");

        Map<String, String> response = new LinkedHashMap<>();
        response.put("Result", didl.toString());
        response.put("NumberReturned", Integer.toString(toIndex - fromIndex));
        response.put("TotalMatches", Integer.toString(totalMatches));
        response.put("UpdateID", "1");
        return response;
    }

    private MediaObject metadataObject(String objectId) throws IOException, UpnpFault {
        if ("0".equals(objectId)) {
            return new MediaObject("0", "-1", null, null, serverName(),
                    null, -1, 0, true, loadRootObjects().size());
        }
        MediaObject object = objects.get(objectId);
        if (object == null) {
            throw new UpnpFault(701, "No such object");
        }
        if (object.directory) {
            try {
                return object.withChildCount(listChildren(object.id).size());
            } catch (IOException | UpnpFault exception) {
                return object.withChildCount(0);
            }
        }
        return object;
    }

    private void appendDIDLObject(StringBuilder didl, MediaObject object) {
        if (object.directory) {
            int childCount = object.childCount;
            if (childCount < 0) {
                try {
                    childCount = listChildren(object.id).size();
                } catch (Exception ignored) {
                    childCount = 0;
                }
            }
            didl.append("<container id=\"").append(xmlEscape(object.id))
                    .append("\" parentID=\"").append(xmlEscape(object.parentId))
                    .append("\" restricted=\"1\" childCount=\"")
                    .append(Math.max(0, childCount))
                    .append("\">")
                    .append("<dc:title>").append(xmlEscape(object.name)).append("</dc:title>")
                    .append("<upnp:class>")
                    .append("0".equals(object.id) ? "object.container" : "object.container.storageFolder")
                    .append("</upnp:class></container>");
            return;
        }

        didl.append("<item id=\"").append(xmlEscape(object.id))
                .append("\" parentID=\"").append(xmlEscape(object.parentId))
                .append("\" restricted=\"1\">")
                .append("<dc:title>").append(xmlEscape(object.name)).append("</dc:title>")
                .append("<upnp:class>").append(upnpClass(object.mimeType))
                .append("</upnp:class>")
                .append("<res protocolInfo=\"http-get:*:")
                .append(xmlEscape(object.mimeType)).append(":").append(DLNA_FEATURES).append("\"");
        if (object.size >= 0) {
            didl.append(" size=\"").append(object.size).append("\"");
        }
        didl.append(">").append(xmlEscape("http://" + address + ":" + port
                + "/media/" + object.id)).append("</res></item>");
    }

    private String upnpClass(String mimeType) {
        if (mimeType == null) {
            return "object.item";
        }
        if (mimeType.startsWith("video/")) {
            return "object.item.videoItem";
        }
        if (mimeType.startsWith("audio/")) {
            return "object.item.audioItem.musicTrack";
        }
        return "object.item.imageItem.photo";
    }

    private String supportedProtocols() {
        Set<String> protocols = new HashSet<>();
        for (String mime : MIME_BY_EXTENSION.values()) {
            protocols.add("http-get:*:" + mime + ":" + DLNA_FEATURES);
        }
        return String.join(",", protocols);
    }

    private void handleEventSubscription(String method, Map<String, String> headers,
                                         OutputStream output) throws IOException {
        Map<String, String> extra = new LinkedHashMap<>();
        if ("SUBSCRIBE".equals(method)) {
            String sid = headers.get("sid");
            if (sid == null || sid.isEmpty()) {
                extra.put("SID", "uuid:" + UUID.randomUUID());
            } else {
                extra.put("SID", sid);
            }
            extra.put("TIMEOUT", "Second-1800");
        }
        sendText(output, 200, "OK", "text/plain; charset=utf-8", "",
                extra, false);
    }

    private void serveMedia(String id, String rangeHeader, OutputStream output,
                            boolean headOnly) throws IOException {
        MediaObject object = objects.get(id);
        if (object == null || object.directory || object.mimeType == null) {
            sendText(output, 404, "Not Found", "text/plain; charset=utf-8",
                    "Media item not found. Browse the library again in VLC.",
                    Collections.emptyMap(), headOnly);
            return;
        }

        long size = object.size;
        ByteRange range = parseRange(rangeHeader, size);
        if (range.invalid) {
            Map<String, String> extra = new LinkedHashMap<>();
            if (size >= 0) {
                extra.put("Content-Range", "bytes */" + size);
            }
            sendText(output, 416, "Range Not Satisfiable", "text/plain; charset=utf-8",
                    "Requested byte range is not available.", extra, headOnly);
            return;
        }

        long responseLength = range.partial ? range.end - range.start + 1 : size;
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("Accept-Ranges", size >= 0 ? "bytes" : "none");
        extra.put("transferMode.dlna.org", "Streaming");
        extra.put("contentFeatures.dlna.org", DLNA_FEATURES);
        if (range.partial && size >= 0) {
            extra.put("Content-Range", "bytes " + range.start + "-" + range.end + "/" + size);
        }
        InputStream media = null;
        if (!headOnly) {
            try {
                media = resolver.openInputStream(object.documentUri);
            } catch (IOException | SecurityException exception) {
                sendText(output, 404, "Not Found", "text/plain; charset=utf-8",
                        "This media item is no longer accessible.",
                        Collections.emptyMap(), false);
                return;
            }
            if (media == null) {
                sendText(output, 404, "Not Found", "text/plain; charset=utf-8",
                        "This media item is no longer accessible.",
                        Collections.emptyMap(), false);
                return;
            }
        }

        sendHeaders(output, range.partial ? 206 : 200,
                range.partial ? "Partial Content" : "OK",
                object.mimeType, responseLength, extra);
        if (headOnly) {
            return;
        }

        ServerStats.streamStarted(CLIENT.get(), object.name, !range.partial || range.start == 0);
        try (InputStream source = media) {
            skipFully(source, range.partial ? range.start : 0);
            byte[] buffer = new byte[64 * 1024];
            long remaining = responseLength;
            while (running) {
                int wanted = buffer.length;
                if (responseLength >= 0) {
                    if (remaining <= 0) {
                        break;
                    }
                    wanted = (int) Math.min(wanted, remaining);
                }
                int read = source.read(buffer, 0, wanted);
                if (read < 0) {
                    break;
                }
                output.write(buffer, 0, read);
                ServerStats.addBytes(read);
                if (responseLength >= 0) {
                    remaining -= read;
                }
            }
            output.flush();
        } finally {
            ServerStats.streamEnded();
        }
    }

    private ByteRange parseRange(String header, long size) {
        if (header == null || header.trim().isEmpty()) {
            return new ByteRange(false, false, 0, size < 0 ? -1 : Math.max(0, size - 1));
        }
        if (size < 0 || !header.toLowerCase(Locale.ROOT).startsWith("bytes=")
                || header.indexOf(',') >= 0) {
            return new ByteRange(false, false, 0, size < 0 ? -1 : Math.max(0, size - 1));
        }

        String value = header.substring(header.indexOf('=') + 1).trim();
        int dash = value.indexOf('-');
        if (dash < 0) {
            return new ByteRange(false, true, 0, 0);
        }
        try {
            String startPart = value.substring(0, dash).trim();
            String endPart = value.substring(dash + 1).trim();
            long start;
            long end;
            if (startPart.isEmpty()) {
                long suffixLength = Long.parseLong(endPart);
                if (suffixLength <= 0 || size == 0) {
                    return new ByteRange(false, true, 0, 0);
                }
                start = Math.max(0, size - suffixLength);
                end = size - 1;
            } else {
                start = Long.parseLong(startPart);
                end = endPart.isEmpty() ? size - 1 : Long.parseLong(endPart);
            }
            if (start < 0 || start >= size || end < start) {
                return new ByteRange(false, true, 0, 0);
            }
            end = Math.min(end, size - 1);
            return new ByteRange(true, false, start, end);
        } catch (NumberFormatException exception) {
            return new ByteRange(false, true, 0, 0);
        }
    }

    private void skipFully(InputStream input, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = input.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
                continue;
            }
            if (input.read() < 0) {
                throw new IOException("Could not seek to the requested media position.");
            }
            remaining--;
        }
    }

    private SoapRequest parseSoap(byte[] body) throws Exception {
        SoapRequest request = new SoapRequest();
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        parser.setInput(new StringReader(new String(body, StandardCharsets.UTF_8)));
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.getEventType() != XmlPullParser.START_TAG) {
                continue;
            }
            String name = parser.getName();
            if ("Browse".equals(name) || "GetSearchCapabilities".equals(name)
                    || "GetSortCapabilities".equals(name) || "GetSystemUpdateID".equals(name)
                    || "GetProtocolInfo".equals(name) || "GetCurrentConnectionIDs".equals(name)
                    || "GetCurrentConnectionInfo".equals(name)) {
                request.action = name;
            } else if (SOAP_ARGUMENTS.contains(name)) {
                request.arguments.put(name, parser.nextText().trim());
            }
        }
        return request;
    }

    private String actionFromHeader(String value) {
        if (value == null) {
            return "";
        }
        String action = value.trim().replace("\"", "");
        int hash = action.lastIndexOf('#');
        return hash >= 0 && hash + 1 < action.length()
                ? action.substring(hash + 1) : action;
    }

    private void sendSoapResponse(OutputStream output, String serviceType, String action,
                                  Map<String, String> values) throws IOException {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
                .append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"")
                .append(" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
                .append("<s:Body><u:").append(action).append("Response xmlns:u=\"")
                .append(serviceType).append("\">");
        for (Map.Entry<String, String> value : values.entrySet()) {
            xml.append("<").append(value.getKey()).append(">")
                    .append(xmlEscape(value.getValue()))
                    .append("</").append(value.getKey()).append(">");
        }
        xml.append("</u:").append(action).append("Response></s:Body></s:Envelope>");
        sendText(output, 200, "OK", "text/xml; charset=utf-8", xml.toString(),
                Collections.emptyMap(), false);
    }

    private void sendSoapFault(OutputStream output, int code, String description)
            throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body><s:Fault><faultcode>s:Client</faultcode>"
                + "<faultstring>UPnPError</faultstring><detail>"
                + "<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\">"
                + "<errorCode>" + code + "</errorCode><errorDescription>"
                + xmlEscape(description) + "</errorDescription></UPnPError>"
                + "</detail></s:Fault></s:Body></s:Envelope>";
        sendText(output, 500, "Internal Server Error", "text/xml; charset=utf-8",
                xml, Collections.emptyMap(), false);
    }

    private Map<String, String> singleton(String key, String value) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put(key, value);
        return result;
    }

    private String serverName() {
        String name = AppPrefs.preferences(context).getString(AppPrefs.SERVER_NAME, "");
        return name == null || name.trim().isEmpty() ? AppPrefs.DEFAULT_SERVER_NAME : name.trim();
    }

    private String deviceDescription() {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\">"
                + "<specVersion><major>1</major><minor>0</minor></specVersion>"
                + "<device><deviceType>" + DEVICE_TYPE + "</deviceType>"
                + "<friendlyName>" + xmlEscape(serverName()) + "</friendlyName>"
                + "<manufacturer>HomeStream</manufacturer>"
                + "<modelDescription>Lightweight DLNA media server for Android</modelDescription>"
                + "<modelName>HomeStream</modelName><modelNumber>1</modelNumber>"
                + "<serialNumber>" + xmlEscape(uuid.substring(5, 13)) + "</serialNumber>"
                + "<UDN>" + xmlEscape(uuid) + "</UDN>"
                + "<iconList>" + iconDescription(48) + iconDescription(120)
                + iconDescription(256) + "</iconList>"
                + "<serviceList>"
                + "<service><serviceType>" + CONTENT_DIRECTORY_TYPE + "</serviceType>"
                + "<serviceId>" + CONTENT_DIRECTORY_ID + "</serviceId>"
                + "<SCPDURL>/contentdirectory.xml</SCPDURL>"
                + "<controlURL>/upnp/control/contentdirectory</controlURL>"
                + "<eventSubURL>/upnp/event/contentdirectory</eventSubURL></service>"
                + "<service><serviceType>" + CONNECTION_MANAGER_TYPE + "</serviceType>"
                + "<serviceId>" + CONNECTION_MANAGER_ID + "</serviceId>"
                + "<SCPDURL>/connectionmanager.xml</SCPDURL>"
                + "<controlURL>/upnp/control/connectionmanager</controlURL>"
                + "<eventSubURL>/upnp/event/connectionmanager</eventSubURL></service>"
                + "</serviceList><presentationURL>/</presentationURL>"
                + "</device></root>";
    }

    private String iconDescription(int size) {
        return "<icon><mimetype>image/png</mimetype><width>" + size
                + "</width><height>" + size + "</height><depth>32</depth>"
                + "<url>/icons/homestream-" + size + ".png</url></icon>";
    }

    private int iconSizeForPath(String path) {
        if ("/icon.png".equals(path) || "/icons/homestream-120.png".equals(path)) {
            return 120;
        }
        if ("/icons/homestream-48.png".equals(path)) {
            return 48;
        }
        if ("/icons/homestream-256.png".equals(path)) {
            return 256;
        }
        return 0;
    }

    private byte[] deviceIcon(int size) throws IOException {
        byte[] cached = iconCache.get(size);
        if (cached != null) {
            return cached;
        }

        Drawable drawable = context.getDrawable(R.drawable.ic_homestream);
        if (drawable == null) {
            throw new IOException("HomeStream icon is unavailable.");
        }
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            drawable.setBounds(0, 0, size, size);
            drawable.draw(new Canvas(bitmap));
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw new IOException("Could not encode the HomeStream icon.");
            }
        } finally {
            bitmap.recycle();
        }

        byte[] icon = output.toByteArray();
        byte[] existing = iconCache.putIfAbsent(size, icon);
        return existing == null ? icon : existing;
    }

    private String contentDirectoryDescription() {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">"
                + "<specVersion><major>1</major><minor>0</minor></specVersion>"
                + "<actionList>"
                + "<action><name>Browse</name><argumentList>"
                + argument("ObjectID", "in", "A_ARG_TYPE_ObjectID")
                + argument("BrowseFlag", "in", "A_ARG_TYPE_BrowseFlag")
                + argument("Filter", "in", "A_ARG_TYPE_Filter")
                + argument("StartingIndex", "in", "A_ARG_TYPE_Index")
                + argument("RequestedCount", "in", "A_ARG_TYPE_Count")
                + argument("SortCriteria", "in", "A_ARG_TYPE_SortCriteria")
                + argument("Result", "out", "A_ARG_TYPE_Result")
                + argument("NumberReturned", "out", "A_ARG_TYPE_Count")
                + argument("TotalMatches", "out", "A_ARG_TYPE_Count")
                + argument("UpdateID", "out", "A_ARG_TYPE_UpdateID")
                + "</argumentList></action>"
                + actionNoArgs("GetSearchCapabilities", "SearchCaps", "A_ARG_TYPE_String")
                + actionNoArgs("GetSortCapabilities", "SortCaps", "A_ARG_TYPE_String")
                + actionNoArgs("GetSystemUpdateID", "Id", "A_ARG_TYPE_UpdateID")
                + "</actionList><serviceStateTable>"
                + stateVariable("A_ARG_TYPE_ObjectID", "string")
                + stateVariable("A_ARG_TYPE_BrowseFlag", "string")
                + stateVariable("A_ARG_TYPE_Filter", "string")
                + stateVariable("A_ARG_TYPE_Index", "ui4")
                + stateVariable("A_ARG_TYPE_Count", "ui4")
                + stateVariable("A_ARG_TYPE_SortCriteria", "string")
                + stateVariable("A_ARG_TYPE_Result", "string")
                + stateVariable("A_ARG_TYPE_UpdateID", "ui4")
                + stateVariable("SystemUpdateID", "ui4")
                + "</serviceStateTable></scpd>";
    }

    private String connectionManagerDescription() {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">"
                + "<specVersion><major>1</major><minor>0</minor></specVersion>"
                + "<actionList>"
                + "<action><name>GetProtocolInfo</name><argumentList>"
                + argument("Source", "out", "A_ARG_TYPE_ProtocolInfo")
                + argument("Sink", "out", "A_ARG_TYPE_ProtocolInfo")
                + "</argumentList></action>"
                + actionNoArgs("GetCurrentConnectionIDs", "ConnectionIDs", "A_ARG_TYPE_String")
                + "<action><name>GetCurrentConnectionInfo</name><argumentList>"
                + argument("ConnectionID", "in", "A_ARG_TYPE_ConnectionID")
                + argument("RcsID", "out", "A_ARG_TYPE_ConnectionID")
                + argument("AVTransportID", "out", "A_ARG_TYPE_ConnectionID")
                + argument("ProtocolInfo", "out", "A_ARG_TYPE_ProtocolInfo")
                + argument("PeerConnectionManager", "out", "A_ARG_TYPE_ConnectionManager")
                + argument("PeerConnectionID", "out", "A_ARG_TYPE_ConnectionID")
                + argument("Direction", "out", "A_ARG_TYPE_Direction")
                + argument("Status", "out", "A_ARG_TYPE_ConnectionStatus")
                + "</argumentList></action></actionList><serviceStateTable>"
                + stateVariable("A_ARG_TYPE_ProtocolInfo", "string")
                + stateVariable("A_ARG_TYPE_String", "string")
                + stateVariable("A_ARG_TYPE_ConnectionID", "i4")
                + stateVariable("A_ARG_TYPE_ConnectionManager", "string")
                + stateVariable("A_ARG_TYPE_Direction", "string")
                + stateVariable("A_ARG_TYPE_ConnectionStatus", "string")
                + "</serviceStateTable></scpd>";
    }

    private String actionNoArgs(String action, String output, String relatedStateVariable) {
        return "<action><name>" + action + "</name><argumentList>"
                + argument(output, "out", relatedStateVariable)
                + "</argumentList></action>";
    }

    private String argument(String name, String direction, String relatedStateVariable) {
        return "<argument><name>" + name + "</name><direction>" + direction
                + "</direction><relatedStateVariable>" + relatedStateVariable
                + "</relatedStateVariable></argument>";
    }

    private String stateVariable(String name, String dataType) {
        return "<stateVariable sendEvents=\"no\"><name>" + name + "</name><dataType>"
                + dataType + "</dataType></stateVariable>";
    }

    private void ssdpLoop() {
        byte[] buffer = new byte[8192];
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                ssdpSocket.receive(packet);
                String message = new String(packet.getData(), packet.getOffset(),
                        packet.getLength(), StandardCharsets.US_ASCII);
                handleSearch(message, packet.getAddress(), packet.getPort());
            } catch (SocketException exception) {
                if (running) {
                    android.util.Log.w(TAG, "SSDP listener stopped unexpectedly", exception);
                }
                return;
            } catch (IOException exception) {
                if (running) {
                    android.util.Log.w(TAG, "SSDP receive failed", exception);
                }
            }
        }
    }

    private void handleSearch(String message, InetAddress source, int sourcePort) {
        String[] lines = message.split("\\r?\\n");
        if (lines.length == 0 || !lines[0].toUpperCase(Locale.ROOT).startsWith("M-SEARCH")) {
            return;
        }

        boolean discover = false;
        String searchTarget = null;
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String name = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if ("MAN".equalsIgnoreCase(name) && value.toLowerCase(Locale.ROOT).contains("discover")) {
                discover = true;
            } else if ("ST".equalsIgnoreCase(name)) {
                searchTarget = value;
            }
        }
        if (!discover || searchTarget == null) {
            return;
        }

        for (String target : discoveryTargets()) {
            if ("ssdp:all".equalsIgnoreCase(searchTarget)
                    || target.equalsIgnoreCase(searchTarget)) {
                sendSearchResponse(source, sourcePort, target);
            }
        }
    }

    private List<String> discoveryTargets() {
        List<String> targets = new ArrayList<>();
        targets.add("upnp:rootdevice");
        targets.add(uuid);
        targets.add(DEVICE_TYPE);
        targets.add(CONTENT_DIRECTORY_TYPE);
        targets.add(CONNECTION_MANAGER_TYPE);
        return targets;
    }

    private String usnFor(String target) {
        return target.equals(uuid) ? uuid : uuid + "::" + target;
    }

    private void sendSearchResponse(InetAddress destination, int destinationPort, String target) {
        String response = "HTTP/1.1 200 OK\r\n"
                + "CACHE-CONTROL: max-age=" + SSDP_MAX_AGE_SECONDS + "\r\n"
                + "EXT:\r\n"
                + "LOCATION: http://" + address + ":" + port + "/device.xml\r\n"
                + "SERVER: " + SERVER_HEADER + "\r\n"
                + "ST: " + target + "\r\n"
                + "USN: " + usnFor(target) + "\r\n"
                + "\r\n";
        sendDatagram(response, destination, destinationPort);
    }

    private void sendAlive() {
        for (String target : discoveryTargets()) {
            String message = "NOTIFY * HTTP/1.1\r\n"
                    + "HOST: " + SSDP_GROUP + ":" + SSDP_PORT + "\r\n"
                    + "CACHE-CONTROL: max-age=" + SSDP_MAX_AGE_SECONDS + "\r\n"
                    + "LOCATION: http://" + address + ":" + port + "/device.xml\r\n"
                    + "NT: " + target + "\r\n"
                    + "NTS: ssdp:alive\r\n"
                    + "SERVER: " + SERVER_HEADER + "\r\n"
                    + "USN: " + usnFor(target) + "\r\n"
                    + "\r\n";
            sendDatagram(message, multicastAddress(), SSDP_PORT);
        }
    }

    private void sendByebye() {
        for (String target : discoveryTargets()) {
            String message = "NOTIFY * HTTP/1.1\r\n"
                    + "HOST: " + SSDP_GROUP + ":" + SSDP_PORT + "\r\n"
                    + "NT: " + target + "\r\n"
                    + "NTS: ssdp:byebye\r\n"
                    + "USN: " + usnFor(target) + "\r\n"
                    + "\r\n";
            sendDatagram(message, multicastAddress(), SSDP_PORT);
        }
    }

    private InetAddress multicastAddress() {
        try {
            return InetAddress.getByName(SSDP_GROUP);
        } catch (IOException exception) {
            return null;
        }
    }

    private void sendDatagram(String message, InetAddress destination, int destinationPort) {
        MulticastSocket socket = ssdpSocket;
        if (socket == null || destination == null || socket.isClosed()) {
            return;
        }
        byte[] bytes = message.getBytes(StandardCharsets.US_ASCII);
        DatagramPacket packet = new DatagramPacket(bytes, bytes.length, destination, destinationPort);
        try {
            synchronized (socket) {
                socket.send(packet);
            }
        } catch (IOException exception) {
            if (running) {
                android.util.Log.d(TAG, "Could not send SSDP announcement", exception);
            }
        }
    }

    private String readLine(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        boolean readAny = false;
        while (line.size() <= maxBytes) {
            int value = input.read();
            if (value < 0) {
                return readAny ? line.toString(StandardCharsets.US_ASCII.name()) : null;
            }
            readAny = true;
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                line.write(value);
            }
        }
        if (line.size() > maxBytes) {
            throw new IOException("HTTP header line is too long.");
        }
        return line.toString(StandardCharsets.US_ASCII.name());
    }

    private Map<String, String> readHeaders(InputStream input) throws IOException {
        Map<String, String> headers = new HashMap<>();
        int totalBytes = 0;
        while (true) {
            String line = readLine(input, MAX_HEADER_BYTES);
            if (line == null || line.isEmpty()) {
                return headers;
            }
            totalBytes += line.length();
            if (totalBytes > MAX_HEADER_BYTES) {
                throw new IOException("HTTP headers are too large.");
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            headers.put(key, value);
        }
    }

    private int parseContentLength(String value) throws IOException {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        try {
            int length = Integer.parseInt(value.trim());
            if (length < 0) {
                throw new IOException("Invalid Content-Length.");
            }
            return length;
        } catch (NumberFormatException exception) {
            throw new IOException("Invalid Content-Length.", exception);
        }
    }

    private byte[] readBytes(InputStream input, int length) throws IOException {
        byte[] result = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(result, offset, length - offset);
            if (read < 0) {
                throw new IOException("Incomplete HTTP request body.");
            }
            offset += read;
        }
        return result;
    }

    private void sendText(OutputStream output, int code, String reason, String contentType,
                          String value, Map<String, String> extra, boolean headOnly)
            throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        sendHeaders(output, code, reason, contentType, bytes.length, extra);
        if (!headOnly) {
            output.write(bytes);
            output.flush();
        }
    }

    private void sendBytes(OutputStream output, int code, String reason, String contentType,
                           byte[] value, boolean headOnly) throws IOException {
        sendHeaders(output, code, reason, contentType, value.length, Collections.emptyMap());
        if (!headOnly) {
            output.write(value);
            output.flush();
        }
    }

    private void sendHeaders(OutputStream output, int code, String reason, String contentType,
                             long contentLength, Map<String, String> extra) throws IOException {
        StringBuilder headers = new StringBuilder();
        headers.append("HTTP/1.1 ").append(code).append(" ").append(reason).append("\r\n")
                .append("Server: ").append(SERVER_HEADER).append("\r\n")
                .append("Connection: close\r\n")
                .append("Content-Type: ").append(contentType).append("\r\n");
        if (contentLength >= 0) {
            headers.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        for (Map.Entry<String, String> header : extra.entrySet()) {
            headers.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
        }
        headers.append("\r\n");
        output.write(headers.toString().getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private int parseNonNegative(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private String xmlEscape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static final class NetworkRoute {
        final NetworkInterface networkInterface;
        final InetAddress address;

        NetworkRoute(NetworkInterface networkInterface, InetAddress address) {
            this.networkInterface = networkInterface;
            this.address = address;
        }
    }

    private static final class DocumentData {
        final String name;
        final String providerMime;
        final String mimeType;
        final boolean directory;
        final long size;
        final long modified;

        DocumentData(String name, String providerMime, String mimeType,
                     boolean directory, long size, long modified) {
            this.name = name == null || name.isEmpty() ? "Untitled" : name;
            this.providerMime = providerMime;
            this.mimeType = mimeType;
            this.directory = directory;
            this.size = size;
            this.modified = modified;
        }
    }

    private static final class MediaObject {
        final String id;
        final String parentId;
        final Uri treeUri;
        final Uri documentUri;
        final String name;
        final String mimeType;
        final long size;
        final long modified;
        final boolean directory;
        final int childCount;

        MediaObject(String id, String parentId, Uri treeUri, Uri documentUri,
                    String name, String mimeType, long size, long modified, boolean directory) {
            this(id, parentId, treeUri, documentUri, name, mimeType, size, modified,
                    directory, directory ? -1 : 0);
        }

        MediaObject(String id, String parentId, Uri treeUri, Uri documentUri,
                    String name, String mimeType, long size, long modified,
                    boolean directory, int childCount) {
            this.id = id;
            this.parentId = parentId;
            this.treeUri = treeUri;
            this.documentUri = documentUri;
            this.name = name == null || name.isEmpty() ? "Untitled" : name;
            this.mimeType = mimeType;
            this.size = size;
            this.modified = modified;
            this.directory = directory;
            this.childCount = childCount;
        }

        MediaObject withChildCount(int count) {
            return new MediaObject(id, parentId, treeUri, documentUri, name, mimeType,
                    size, modified, directory, count);
        }
    }

    private static final class ByteRange {
        final boolean partial;
        final boolean invalid;
        final long start;
        final long end;

        ByteRange(boolean partial, boolean invalid, long start, long end) {
            this.partial = partial;
            this.invalid = invalid;
            this.start = start;
            this.end = end;
        }
    }

    private static final class SoapRequest {
        String action = "";
        final Map<String, String> arguments = new HashMap<>();
    }

    private static final class UpnpFault extends Exception {
        final int code;

        UpnpFault(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
