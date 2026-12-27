package dev.caraalink.carapp.fauto.notify

/**
 * The minimal slice of the car host that [MessagingScreen] needs, so the messaging UI does not
 * depend on a full runtime implementation:
 *
 * - [screenBack] lets the screen handle the car's back key (to leave a conversation or the reply
 *   editor before the host leaves the app);
 * - [notice] shows a brief toast-like message on the car screen.
 *
 * `dev.caraalink.carapp.fauto.host.CarRuntime` already has both members; it is adapted in
 * `MessagingScreen.kt`. AutoDeck's own runtime can implement this interface directly (or be
 * wrapped the same way) when the messaging entry is wired up there.
 */
interface MessagingHost {
    /** Installed by a screen with its own back stack; returns true when it handled back. */
    var screenBack: (() -> Boolean)?

    /** Brief confirmation/error message on the car screen. */
    fun notice(title: String, text: String)
}
