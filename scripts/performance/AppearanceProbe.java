import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.prefs.Preferences;
import studio.iey.DesktopAppearanceStore;

/** Alternate a single switch in an isolated node. Count notifications outside the timed calls. */
class AppearanceProbe {
    public static void main(String[] args) throws Exception {
        var node = Preferences.userRoot().node("studio/iey/tests/" + UUID.randomUUID());
        try {
            var store = new DesktopAppearanceStore(node);
            node.putBoolean("lyricBlur", false);
            var off = store.read();
            node.putBoolean("lyricBlur", true);
            var on = store.read();
            for (int i = 0; i < 100; i++) store.save(i % 2 == 0 ? off : on);

            var writes = new AtomicInteger();
            var drained = new CountDownLatch(1);
            node.addPreferenceChangeListener(event -> {
                if (event.getKey().equals("end")) drained.countDown();
                else writes.incrementAndGet();
            });
            long[] nanos = new long[500];
            for (int i = 0; i < nanos.length; i++) {
                long start = System.nanoTime();
                store.save(i % 2 == 0 ? off : on);
                nanos[i] = System.nanoTime() - start;
            }
            node.put("end", "true");
            if (!drained.await(10, TimeUnit.SECONDS) || !store.read().equals(on)) {
                throw new AssertionError("Preference events or final settings missing");
            }
            Arrays.sort(nanos);
            System.out.printf("%d,%d,%d,%d%n", writes.get(), nanos[249], nanos[474], nanos[499]);
        } finally {
            node.removeNode();
            node.flush();
        }
    }
}
