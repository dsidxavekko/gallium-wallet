package app.gallium.wallet

/**
 * Decides when something from outside the app (a payment link, a reminder, a widget button) may replace the open
 * screen. Never while a payment is on its way, and not right after it either: the screen that was paying shows the
 * result, so the wait goes on until the person has left it.
 */
internal class ExternalOpenGate {

    private var waitingOn: String? = null

    /** [screen] identifies the screen on top now; [paying] is true while a payment is on its way. */
    fun mayOpen(paying: Boolean, screen: String?): Boolean {
        if (screen == null) return false
        if (paying) {
            waitingOn = screen
            return false
        }
        if (waitingOn == screen) return false
        waitingOn = null
        return true
    }
}
