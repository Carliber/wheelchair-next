package appeng.api;

/** API stub — entry point; runtime class is AE2's. */
public final class AEApi {
    private AEApi() {
    }

    public static IAppEngApi instance() {
        throw new IllegalStateException("appeng.api stub must never run; AE2 should supply the real class");
    }
}
