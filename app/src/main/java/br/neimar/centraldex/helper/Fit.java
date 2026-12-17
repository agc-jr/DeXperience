package br.neimar.centraldex.helper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Tela cheia" for apps that won't stay maximized in DeX (Netflix). Netflix asks for a portrait
 * screen, and DeX answers by shrinking its window to a phone; then it asks for landscape for a
 * video, and gets a small landscape window. While the app is open:
 *   - the DeX screen ignores what apps ask about orientation (wm set-ignore-orientation-request),
 *   - every window of the app that is not over the whole screen is made resizable and stretched
 *     (am task resizeable / resize).
 * Both are shell commands: the app can't, the helper can. FIT OFF (or the app closing the
 * connection) puts the screen back as it was.
 */
final class Fit {
    private static final Pattern ROOT = Pattern.compile("^RootTask id=\\d+ bounds=.* displayId=(\\d+)");
    private static final Pattern TASK = Pattern.compile("^\\s+taskId=(\\d+): ([A-Za-z0-9_.]+)/\\S+ bounds=\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");
    private static final long MAX_MS = 6 * 3600 * 1000L;   // a safety net if FIT OFF never comes
    private static Thread sRunning;
    private static int sDisplay = -1;
    private static boolean sWasIgnoring;

    private Fit() { }

    static synchronized void start(String pkg, int display, int l, int t, int r, int b) {
        stop();
        sDisplay = display;
        sWasIgnoring = out("wm", "get-ignore-orientation-request", "-d", String.valueOf(display)).contains("true");
        out("wm", "set-ignore-orientation-request", "-d", String.valueOf(display), "true");
        sRunning = new Thread(() -> run(pkg, display, l, t, r, b), "fit");
        sRunning.start();
    }

    static synchronized void stop() {
        if (sRunning != null) {
            sRunning.interrupt();
            sRunning = null;
        }
        if (sDisplay >= 0) {
            if (!sWasIgnoring)
                out("wm", "set-ignore-orientation-request", "-d", String.valueOf(sDisplay), "false");
            System.out.println("tela cheia: tela #" + sDisplay + " de volta ao normal");
            sDisplay = -1;
        }
    }

    private static void run(String pkg, int display, int l, int t, int r, int b) {
        long end = System.currentTimeMillis() + MAX_MS;
        System.out.println("tela cheia: cuidando de " + pkg + " na tela #" + display);
        try {
            while (System.currentTimeMillis() < end && !Thread.currentThread().isInterrupted()) {
                int shown = -1;
                for (String line : out("am", "stack", "list").split("\n")) {
                    Matcher m = ROOT.matcher(line);
                    if (m.find()) { shown = Integer.parseInt(m.group(1)); continue; }
                    m = TASK.matcher(line);
                    if (!m.find() || shown != display || !pkg.equals(m.group(2))) continue;
                    boolean full = Integer.parseInt(m.group(3)) <= l && Integer.parseInt(m.group(4)) <= t
                            && Integer.parseInt(m.group(5)) >= r && Integer.parseInt(m.group(6)) >= b;
                    if (full) continue;
                    String task = m.group(1);
                    out("am", "task", "resizeable", task, "2");
                    // Maximized, like DeX's own button: no title bar, the whole screen. If DeX
                    // won't, the window is at least stretched over the free area.
                    if (maximize(Integer.parseInt(task))) {
                        System.out.println("tela cheia: janela " + task + " de " + pkg + " maximizada");
                    } else {
                        out("am", "task", "resize", task, String.valueOf(l), String.valueOf(t), String.valueOf(r), String.valueOf(b));
                        System.out.println("tela cheia: janela " + task + " de " + pkg + " esticada");
                    }
                }
                Thread.sleep(1000);
            }
        } catch (InterruptedException stopped) {
            // FIT OFF, or another app opened with the option
        }
    }

    private static final int WINDOWING_MODE_FULLSCREEN = 1;

    /**
     * Takes the task out of its freeform window, as DeX's maximize button does: a window
     * container transaction that sets the task's windowing mode to fullscreen.
     */
    private static boolean maximize(int task) {
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            Object token = null;
            for (java.lang.reflect.Method m : atm.getClass().getMethods()) {
                if (!m.getName().equals("getTasks")) continue;
                Class<?>[] pt = m.getParameterTypes();
                Object[] a = new Object[pt.length];
                for (int i = 0; i < pt.length; i++)
                    a[i] = pt[i] == int.class ? (i == 0 ? 100 : -1) : pt[i] == boolean.class ? Boolean.FALSE : null;
                for (Object info : (java.util.List<?>) m.invoke(atm, a)) {
                    Class<?> k = Class.forName("android.app.TaskInfo");
                    if (k.getField("taskId").getInt(info) == task) { token = k.getField("token").get(info); break; }
                }
                break;
            }
            if (token == null) return false;
            Class<?> wctClass = Class.forName("android.window.WindowContainerTransaction");
            Object wct = wctClass.getConstructor().newInstance();
            for (java.lang.reflect.Method m : wctClass.getMethods()) {
                if (m.getName().equals("setWindowingMode") && m.getParameterCount() == 2)
                    m.invoke(wct, token, WINDOWING_MODE_FULLSCREEN);
            }
            Object woc = atm.getClass().getMethod("getWindowOrganizerController").invoke(atm);
            for (java.lang.reflect.Method m : woc.getClass().getMethods()) {
                if (m.getName().equals("applyTransaction") && m.getParameterCount() == 1) {
                    m.invoke(woc, wct);
                    return true;
                }
            }
        } catch (Exception e) {
            System.out.println("tela cheia: não maximizei " + task + " (" + (e.getCause() != null ? e.getCause() : e) + ")");
        }
        return false;
    }

    /** Runs a command and gives back what it printed. */
    static String out(String... cmd) {
        StringBuilder s = new StringBuilder();
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = in.readLine()) != null) s.append(l).append('\n');
            }
            p.waitFor();
        } catch (Exception e) {
            System.out.println("tela cheia: " + e);
        }
        return s.toString();
    }
}
