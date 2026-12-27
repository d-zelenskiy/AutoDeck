package kotlin.coroutines.jvm.internal;

/**
 * Compatibility shim for Kadb 1.3.0, which is compiled with Kotlin 2.2 and references
 * this stdlib 2.2 helper from its TLS coroutine code. The app compiles with Kotlin 1.9.24,
 * whose stdlib does not ship it yet; the method simply clears a spilled local variable.
 */
public final class SpillingKt {
    private SpillingKt() {}

    public static final Object nullOutSpilledVariable(Object value) {
        return null;
    }
}
