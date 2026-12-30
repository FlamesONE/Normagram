package org.telegram.memo;

final class Delivery {
    static int date(int now, int explicit, boolean automatic) {
        return automatic && explicit == 0 ? now + 30 : explicit;
    }

    static boolean retry(boolean automatic, String reason) {
        return automatic && reason != null && switch (reason) {
            case "SCHEDULE_TOO_MUCH", "SCHEDULE_BOT_NOT_ALLOWED", "SCHEDULE_DATE_INVALID",
                 "SCHEDULE_DATE_TOO_LATE", "SCHEDULE_NOT_ALLOWED" -> true;
            default -> false;
        };
    }
}
