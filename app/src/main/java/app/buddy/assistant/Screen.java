package app.buddy.assistant;

import android.app.Activity;
import android.os.Bundle;

/** Base for Buddy's screens: applies the theme and rebuilds when the appearance settings change. */
abstract class Screen extends Activity {
    private String themeKey;

    @Override
    protected void onCreate(Bundle state) {
        Theme.apply(this);
        themeKey = Theme.key();
        super.onCreate(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        BuddyService.restoreAccess(this); // before the screen says the service is off: Buddy may switch it back on itself
        Theme.load(this);
        if (!Theme.key().equals(themeKey)) recreate();
    }

    /** Started full-display Buddy screens and any screen held only because the display turned off (main thread). */
    private static final java.util.Set<Screen> STARTED = new java.util.HashSet<>();
    private static Screen darkHeld;
    private static final Runnable CLEAR_DARK = () -> {
        if (darkHeld != null) {
            darkHeld = null;
            BuddyService svc = BuddyService.get();
            if (svc != null && STARTED.isEmpty()) svc.applyBubbleSetting();
        }
    };

    /** One of Buddy's own screens is open: the bubble can keep out of its way (see Bubble.applyEnabled). */
    static boolean anyOpen() {
        return !STARTED.isEmpty() || darkHeld != null;
    }

    /** Phone unlocked: if Buddy is not brought back to the front shortly, release any screen held across lock. */
    static void onUnlocked() {
        if (darkHeld == null) return;
        BuddyService svc = BuddyService.get();
        if (svc != null) {
            svc.mainHandler().removeCallbacks(CLEAR_DARK);
            svc.mainHandler().postDelayed(CLEAR_DARK, 600);
        } else {
            darkHeld = null;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        // only a screen that has the user's whole display: not Buddy in half of a split screen or in a small window,
        // where the bubble belongs to the app beside it, and not a screen an agent opened on its hidden display
        android.view.Display d = getDisplay();
        if ((d != null && d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) || isInMultiWindowMode()) return;
        BuddyService svc = BuddyService.get();
        if (svc != null) svc.mainHandler().removeCallbacks(CLEAR_DARK);
        darkHeld = null;
        boolean wasEmpty = STARTED.isEmpty();
        STARTED.add(this);
        if (wasEmpty) bubbleFollows(0);
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean wasIn = STARTED.remove(this);
        // the phone's screen went off with Buddy in front: it is still the screen the user comes back to, and uncounted
        // the bubble would pop in over it at the unlock, before onStart counts it again
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        if (wasIn && !isFinishing() && !isChangingConfigurations() && pm != null && !pm.isInteractive()) {
            darkHeld = this;
            return;
        }
        if (darkHeld == this) darkHeld = null;
        if (STARTED.isEmpty() && darkHeld == null) bubbleFollows(300);
    }

    @Override
    protected void onDestroy() {
        STARTED.remove(this);
        if (darkHeld == this) darkHeld = null;
        if (STARTED.isEmpty() && darkHeld == null) bubbleFollows(300);
        super.onDestroy();
    }

    private static void bubbleFollows(long ms) {
        BuddyService svc = BuddyService.get();
        if (svc != null) svc.mainHandler().postDelayed(() -> {
            if (BuddyService.get() == svc) svc.applyBubbleSetting();
        }, ms);
    }

    /** Re-apply the theme in place (after a change made on this screen). */
    protected void rethemed() {
        Theme.apply(this);
        themeKey = Theme.key();
    }
}
