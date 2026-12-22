package com.homestream;

final class AutoStop {
    static final int[] OPTIONS = {0, 30, 60, 120, 240};

    private AutoStop() {
    }

    static String label(int minutes) {
        if (minutes <= 0) {
            return "Never";
        }
        return minutes < 60 ? minutes + " min" : (minutes / 60) + (minutes == 60 ? " hour" : " hours");
    }
}
