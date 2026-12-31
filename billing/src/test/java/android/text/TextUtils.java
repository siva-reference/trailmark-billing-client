package android.text;

/**
 * Purchase.getOrderId() calls TextUtils.isEmpty(), and Android's stub jar throws "not
 * mocked" in JVM tests. Test classes come before the stub jar, so this one is used.
 * Turning on isReturnDefaultValues instead would answer false for an empty string, and a
 * pending purchase would seem to have an order ID.
 */
public final class TextUtils {
    private TextUtils() {}

    public static boolean isEmpty(CharSequence text) {
        return text == null || text.length() == 0;
    }
}
