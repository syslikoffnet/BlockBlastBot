package com.bbbot.autoplayer.util;

/** Pure parser for focused-app lines emitted by different Android dumpsys versions. */
public final class ForegroundEvidence {
    public enum Verdict {
        GAME,
        OTHER_APP,
        UNKNOWN
    }

    private ForegroundEvidence() {}

    public static Verdict parse(String output, String expectedPackage) {
        if (output == null || output.trim().isEmpty()
                || expectedPackage == null || expectedPackage.trim().isEmpty()) {
            return Verdict.UNKNOWN;
        }
        String packageLower = expectedPackage.trim().toLowerCase(java.util.Locale.ROOT);
        int bestPriority = Integer.MAX_VALUE;
        boolean sawBestRecord = false;
        boolean gameAtBestPriority = false;
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            int priority = focusPriority(lower);
            if (priority < 0 || isEmptyFocusedRecord(lower)) continue;
            if (priority < bestPriority) {
                bestPriority = priority;
                sawBestRecord = true;
                gameAtBestPriority = containsPackage(lower, packageLower);
            } else if (priority == bestPriority) {
                sawBestRecord = true;
                gameAtBestPriority |= containsPackage(lower, packageLower);
            }
        }
        if (!sawBestRecord) return Verdict.UNKNOWN;
        return gameAtBestPriority ? Verdict.GAME : Verdict.OTHER_APP;
    }

    static boolean containsPackage(String line, String packageName) {
        int from = 0;
        while (true) {
            int index = line.indexOf(packageName, from);
            if (index < 0) return false;
            int end = index + packageName.length();
            boolean leftBoundary = index == 0 || !isPackageCharacter(line.charAt(index - 1));
            boolean rightBoundary = end == line.length() || !isPackageCharacter(line.charAt(end));
            if (leftBoundary && rightBoundary) return true;
            from = index + 1;
        }
    }

    private static int focusPriority(String lowerLine) {
        if (lowerLine.contains("mcurrentfocus") || lowerLine.contains("currentfocus")
                || lowerLine.contains("focusedwindow")) return 0;
        if (lowerLine.contains("topresumedactivity")
                || lowerLine.contains("mresumedactivity")
                || lowerLine.contains("resumedactivity")) return 1;
        if (lowerLine.contains("mfocusedapp")
                || lowerLine.contains("focusedapplication")) return 2;
        return -1;
    }

    private static boolean isEmptyFocusedRecord(String lowerLine) {
        String compact = lowerLine.replace(" ", "");
        return compact.endsWith("=null") || compact.endsWith(":null")
                || compact.endsWith("=<none>") || compact.endsWith(":<none>");
    }

    private static boolean isPackageCharacter(char value) {
        return (value >= 'a' && value <= 'z')
                || (value >= '0' && value <= '9')
                || value == '_' || value == '.';
    }
}
