package br.neimar.centraldex.helper;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Numbers Android keeps from apps but lets the shell read: CPU and GPU temperature and load.
 * Answer to STATS: "S <cpu °C> <gpu °C> <cpu %> <gpu %> <skin °C>" (-1 when unknown).
 */
final class Stats {
    private static List<File> sCpuZones, sGpuZones;
    private static long sLastBusy = -1, sLastTotal = -1;

    private Stats() { }

    static String line() {
        if (sCpuZones == null) findZones();
        return "S " + max(sCpuZones) + " " + max(sGpuZones) + " " + cpuLoad() + " " + gpuLoad() + " " + skin();
    }

    private static void findZones() {
        sCpuZones = new ArrayList<>();
        sGpuZones = new ArrayList<>();
        File[] zs = new File("/sys/class/thermal").listFiles();
        if (zs == null) return;
        for (File z : zs) {
            String t = read(new File(z, "type"));
            if (t == null) continue;
            if (t.startsWith("cpu-") && t.endsWith("-usr")) sCpuZones.add(new File(z, "temp"));
            else if (t.startsWith("gpuss-") && t.endsWith("-usr")) sGpuZones.add(new File(z, "temp"));
        }
    }

    private static int max(List<File> zones) {
        int m = -1;
        for (File f : zones) {
            try { m = Math.max(m, Math.round(Integer.parseInt(read(f)) / 1000f)); } catch (Exception ignored) { }
        }
        return m;
    }

    private static int cpuLoad() {
        try {
            String[] p = read(new File("/proc/stat")).split("\n")[0].trim().split("\\s+");
            long total = 0;
            for (int i = 1; i < p.length; i++) total += Long.parseLong(p[i]);
            long idle = Long.parseLong(p[4]) + Long.parseLong(p[5]);
            long busy = total - idle;
            int pct = -1;
            if (sLastTotal >= 0 && total > sLastTotal)
                pct = Math.round(100f * (busy - sLastBusy) / (total - sLastTotal));
            sLastBusy = busy;
            sLastTotal = total;
            return pct;
        } catch (Exception e) {
            return -1;
        }
    }

    private static int gpuLoad() {
        try {
            return Integer.parseInt(read(new File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"))
                    .replace("%", "").trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** The skin temperature from the thermal service (what Samsung throttles on). */
    private static int skin() {
        try {
            Process p = new ProcessBuilder("dumpsys", "thermalservice").redirectErrorStream(true).start();
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            String l;
            int v = -1;
            while ((l = r.readLine()) != null) {
                if (l.contains("mName=SKIN") && l.contains("mValue=")) {
                    String s = l.substring(l.indexOf("mValue=") + 7);
                    v = Math.round(Float.parseFloat(s.substring(0, s.indexOf(','))));
                    break;
                }
            }
            p.destroy();
            return v;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath())).trim();
        } catch (Exception e) {
            return null;
        }
    }
}
