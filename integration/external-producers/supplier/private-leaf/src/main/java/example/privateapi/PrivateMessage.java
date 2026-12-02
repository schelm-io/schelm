package example.privateapi;

/** Ordinary transitive implementation dependency, without ScHelm metadata. */
public final class PrivateMessage {
    private PrivateMessage() {}
    public static String text() { return "private-leaf"; }
}
