package example.supplier;

import example.privateapi.PrivateMessage;

public final class Messages {
    private Messages() {}
    public static String text() { return "supplier/" + PrivateMessage.text(); }
}
