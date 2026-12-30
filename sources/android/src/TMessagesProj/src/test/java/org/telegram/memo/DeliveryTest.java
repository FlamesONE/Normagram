package org.telegram.memo;

public class DeliveryTest {
    public static void main(String[] args) {
        int uploadFinished = 100 + 77;
        if (Delivery.date(uploadFinished, 0, true) != 207
                || Delivery.date(uploadFinished, 333, true) != 333
                || Delivery.date(uploadFinished, 0, false) != 0
                || !Delivery.retry(true, "SCHEDULE_DATE_INVALID")
                || Delivery.retry(false, "SCHEDULE_NOT_ALLOWED")
                || Delivery.retry(true, "TIMEOUT")) throw new AssertionError();
        System.out.println("PASS post-upload delay, explicit date, one retry only on schedule rejection");
    }
}
