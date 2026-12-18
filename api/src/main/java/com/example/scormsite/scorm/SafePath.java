package com.example.scormsite.scorm;

/** 套件內的相對路徑檢查：上傳（zip slip）與讀檔共用同一個規則。 */
public final class SafePath {

    private SafePath() {
    }

    public static boolean isSafe(String path) {
        if (path == null || path.isEmpty() || path.length() > 1000) {
            return false;
        }
        if (path.startsWith("/") || path.contains("\\") || path.indexOf('\0') >= 0 || path.contains(":")) {
            return false;
        }
        for (String seg : path.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) {
                return false;
            }
            for (char c : seg.toCharArray()) {
                if (c < 0x20 || c == 0x7f) {
                    return false;
                }
            }
        }
        return true;
    }
}
