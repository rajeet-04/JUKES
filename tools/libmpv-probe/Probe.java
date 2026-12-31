// Spike: can libmpv do everything desktop PlaybackManager needs from JavaFX?
// Run: java --enable-native-access=ALL-UNNAMED -cp jna.jar Probe.java <ao> <media...>   (ao: null, coreaudio, pulse, "" = auto)
// Env MPVLIB overrides the library name or path.
import com.sun.jna.*;
import java.util.*;

public class Probe {
    public interface Mpv extends Library {
        Pointer mpv_create();
        int mpv_initialize(Pointer h);
        void mpv_terminate_destroy(Pointer h);
        int mpv_set_option_string(Pointer h, String name, String value);
        int mpv_set_property_string(Pointer h, String name, String value);
        Pointer mpv_get_property_string(Pointer h, String name);
        void mpv_free(Pointer p);
        int mpv_command(Pointer h, String[] args);
        Pointer mpv_wait_event(Pointer h, double timeout);
        String mpv_error_string(int error);
    }
    public interface C extends Library { String setlocale(int category, String locale); }

    static final int END_FILE = 7, FILE_LOADED = 8;
    // Three copies of the signal (full, lows, highs) are measured by one astats, then only the first is kept,
    // so the sound is untouched and channels 3-4 / 5-6 give bass / treble levels.
    static final String LEVELS = "@lv:lavfi=[aformat=channel_layouts=stereo,asplit=3[m][l][h];[l]lowpass=f=250[l1];[h]highpass=f=4000[h1];"
        + "[m][l1][h1]amerge=inputs=3,astats=metadata=1:reset=1,pan=stereo|c0=c0|c1=c1]";

    static Mpv mpv;
    static Pointer h;
    static int failures = 0, endReason = -1, endError = 0;
    static boolean loaded;

    static String get(String n) {
        Pointer p = mpv.mpv_get_property_string(h, n);
        if (p == null) return null;
        String s = p.getString(0, "UTF-8"); mpv.mpv_free(p); return s;
    }
    static double num(String n) { String s = get(n); return s == null ? Double.NaN : Double.parseDouble(s); }
    static void set(String n, String v) { int r = mpv.mpv_set_property_string(h, n, v); if (r < 0) check(false, "set " + n + "=" + v + ": " + mpv.mpv_error_string(r)); }
    static int cmd(String... a) { String[] args = Arrays.copyOf(a, a.length + 1); return mpv.mpv_command(h, args); }

    static void pump(long ms) {
        long end = System.nanoTime() + ms * 1_000_000;
        do {
            Pointer e = mpv.mpv_wait_event(h, 0.02);
            int id = e.getInt(0);
            if (id == FILE_LOADED) loaded = true;
            if (id == END_FILE) { Pointer d = e.getPointer(16); endReason = d.getInt(0); endError = d.getInt(4); }
        } while (System.nanoTime() < end);
    }
    static boolean load(String uri) {
        loaded = false; endReason = -1; endError = 0;
        cmd("loadfile", uri);
        for (int i = 0; i < 300 && !loaded && endReason != 4; i++) pump(50);
        return loaded;
    }
    static void check(boolean ok, String what) { if (!ok) failures++; System.out.println((ok ? "  ok    " : "  FAIL  ") + what); }

    static double level(int channel) {
        String s = get("af-metadata/lv/by-key/lavfi.astats." + channel + ".RMS_level");
        return s == null ? Double.NaN : s.contains("inf") ? -120 : Double.parseDouble(s);
    }

    /** Mean bass level over the same two seconds of the song, with an optional filter in front. */
    static double averageBass(String eq) {
        set("pause", "yes"); set("af", eq + LEVELS); cmd("seek", "10", "absolute+exact"); pump(500); set("pause", "no"); pump(300);
        double sum = 0; int n = 0;
        for (int i = 0; i < 40; i++) { pump(50); double v = level(3); if (!Double.isNaN(v)) { sum += v; n++; } }
        return sum / n;
    }

    public static void main(String[] args) {
        // mpv refuses to start unless LC_NUMERIC is "C"; the JVM may have set the user's locale.
        if (!Platform.isWindows()) Native.load("c", C.class).setlocale(Platform.isMac() ? 4 : 1, "C");
        mpv = Native.load(System.getenv().getOrDefault("MPVLIB", "mpv"), Mpv.class);
        h = mpv.mpv_create();
        if (h == null) throw new IllegalStateException("mpv_create returned null");
        mpv.mpv_set_option_string(h, "vid", "no");
        mpv.mpv_set_option_string(h, "audio-display", "no");
        mpv.mpv_set_option_string(h, "ytdl", "no");
        mpv.mpv_set_option_string(h, "idle", "yes");
        if (!args[0].isEmpty()) mpv.mpv_set_option_string(h, "ao", args[0]);
        int r = mpv.mpv_initialize(h);
        if (r < 0) throw new IllegalStateException("mpv_initialize: " + mpv.mpv_error_string(r));
        System.out.println(get("mpv-version") + ", ffmpeg " + get("ffmpeg-version"));
        set("volume", "0");

        for (int a = 1; a < args.length; a++) {
            System.out.println("\n" + args[a].replaceAll(".*/", ""));
            set("pause", "no"); set("speed", "1"); set("af", "");
            long t0 = System.nanoTime();
            if (!load(args[a])) { check(false, "load, end error: " + mpv.mpv_error_string(endError)); continue; }
            check(true, "loaded in " + (System.nanoTime() - t0) / 1_000_000 + " ms, codec " + get("audio-codec-name") + ", ao " + get("current-ao"));
            double dur = num("duration");
            check(dur > 0, "duration " + dur);
            pump(1500);
            double p = num("time-pos");
            check(p > 0.8 && p < 2.2, "clock advances: " + p);

            set("pause", "yes"); pump(200); double held = num("time-pos"); pump(700);
            check(Math.abs(num("time-pos") - held) < 0.05, "pause holds at " + held);
            set("speed", "1.5"); pump(700); double after = num("time-pos"); pump(700);
            check("yes".equals(get("pause")) && Math.abs(num("time-pos") - after) < 0.05, "speed change while paused stays paused (pos " + held + " -> " + after + " -> " + num("time-pos") + ")");
            set("pause", "no"); pump(300); double s0 = num("time-pos"); long w0 = System.nanoTime(); pump(2000);
            double rate = (num("time-pos") - s0) / ((System.nanoTime() - w0) / 1e9);
            check(rate > 1.3 && rate < 1.7, String.format("speed 1.5 measured %.2f", rate));
            set("speed", "1");

            double target = Math.floor(dur * 0.6) + 0.437;
            set("pause", "yes");
            cmd("seek", String.valueOf(target), "absolute+exact"); pump(1500);
            check(Math.abs(num("time-pos") - target) < 0.1, "exact seek to " + target + " -> " + num("time-pos"));
            cmd("seek", "0", "absolute+exact"); pump(800); set("pause", "no");

            set("af", LEVELS); pump(2500);
            check(!Double.isNaN(level(1)), String.format("levels full %.1f bass %.1f treble %.1f dB", level(1), level(3), level(5)));
            double flat = averageBass("");
            double boosted = averageBass("lavfi=[equalizer=f=100:t=q:w=1:g=12],");
            check(boosted > flat + 3, String.format("bass EQ +12 dB at 100 Hz: average bass %.1f -> %.1f dB", flat, boosted));
            set("af", "");

            set("demuxer-readahead-secs", "20");
            check(get("demuxer-cache-duration") != null, "buffered-ahead readable: " + get("demuxer-cache-duration") + " s");
            endReason = -1;
            cmd("seek", String.valueOf(dur - 1.5), "absolute+exact");
            for (int i = 0; i < 100 && endReason != 0; i++) pump(100);
            check(endReason == 0, "end of file reported");
        }

        System.out.println("\nbad input");
        check(!load("/nonexistent.m4a") && endReason == 4, "missing file reports an error: " + mpv.mpv_error_string(endError));
        mpv.mpv_terminate_destroy(h);
        System.out.println("\n" + (failures == 0 ? "ALL PASSED" : failures + " FAILED"));
        System.exit(failures == 0 ? 0 : 1);
    }
}
