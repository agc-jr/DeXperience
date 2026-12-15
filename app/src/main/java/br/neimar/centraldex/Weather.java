package br.neimar.centraldex;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The weather where the phone is, for the first screen. Open-Meteo (free, no account) with
 * the phone's approximate location, rounded to about 1 km before it leaves the phone.
 * Kept for 30 minutes.
 */
final class Weather {
    interface Show { void show(String big, String small); }

    private static final long KEEP = 30 * 60 * 1000L;
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    private Weather() { }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Shows what is kept at once, then fetches a new one if it is old. */
    static void get(Context ctx, Show s) {
        final Context c = ctx.getApplicationContext();
        SharedPreferences p = Prefs.get(c);
        String big = p.getString("wx_big", null), small = p.getString("wx_small", null);
        if (big != null) s.show(big, small);
        if (!allowed(c)) return;
        if (big != null && System.currentTimeMillis() - p.getLong("wx_at", 0) < KEEP) return;
        new Thread(() -> {
            try {
                Location l = where(c);
                if (l == null) return;
                double lat = Math.round(l.getLatitude() * 100) / 100.0, lon = Math.round(l.getLongitude() * 100) / 100.0;
                JSONObject j = fetch(String.format(Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                                + "&current=temperature_2m,weather_code,is_day"
                                + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                                + "&timezone=auto&forecast_days=1", lat, lon));
                JSONObject cur = j.getJSONObject("current"), day = j.getJSONObject("daily");
                int code = cur.getInt("weather_code");
                boolean isDay = cur.optInt("is_day", 1) == 1;
                String b = icon(code, isDay) + " " + Math.round(cur.getDouble("temperature_2m")) + "°";
                String sm = (city(c, l) != null ? city(c, l) + " • " : "") + text(code)
                        + " • " + Math.round(day.getJSONArray("temperature_2m_max").getDouble(0)) + "° / "
                        + Math.round(day.getJSONArray("temperature_2m_min").getDouble(0)) + "°";
                int rain = day.optJSONArray("precipitation_probability_max") != null
                        ? day.getJSONArray("precipitation_probability_max").optInt(0, -1) : -1;
                if (rain >= 30) sm += " • chuva " + rain + "%";
                final String fb = b, fs = sm;
                Prefs.get(c).edit().putString("wx_big", fb).putString("wx_small", fs)
                        .putLong("wx_at", System.currentTimeMillis()).apply();
                sMain.post(() -> s.show(fb, fs));
            } catch (Exception e) {
                Prefs.log(c, "tempo: " + e.getClass().getSimpleName());
            }
        }, "weather").start();
    }

    @SuppressWarnings("MissingPermission")
    private static Location where(Context c) throws InterruptedException {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location best = null;
        for (String prov : lm.getAllProviders()) {
            try {
                Location l = lm.getLastKnownLocation(prov);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (RuntimeException ignored) { }
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < 6 * 3600_000L) return best;
        if (Build.VERSION.SDK_INT >= 30 && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            final AtomicReference<Location> got = new AtomicReference<>();
            final Object lock = new Object();
            lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, c.getMainExecutor(), l -> {
                synchronized (lock) { got.set(l); lock.notifyAll(); }
            });
            synchronized (lock) { if (got.get() == null) lock.wait(15000); }
            if (got.get() != null) return got.get();
        }
        return best;
    }

    private static String sCity;
    private static Location sCityAt;

    private static String city(Context c, Location l) {
        if (sCity != null && sCityAt != null && sCityAt.distanceTo(l) < 5000) return sCity;
        try {
            List<Address> a = new Geocoder(c, new Locale("pt", "BR")).getFromLocation(l.getLatitude(), l.getLongitude(), 1);
            if (a != null && !a.isEmpty()) {
                String s = a.get(0).getSubAdminArea() != null ? a.get(0).getSubAdminArea() : a.get(0).getLocality();
                if (s != null) { sCity = s; sCityAt = l; }
            }
        } catch (Exception ignored) { }
        return sCity;
    }

    private static JSONObject fetch(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream()))) {
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l);
            return new JSONObject(sb.toString());
        } finally {
            h.disconnect();
        }
    }

    private static String icon(int code, boolean day) {
        if (code == 0) return day ? "☀️" : "🌙";
        if (code <= 2) return day ? "🌤️" : "☁️";
        if (code == 3) return "☁️";
        if (code == 45 || code == 48) return "🌫️";
        if (code >= 51 && code <= 57) return "🌦️";
        if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return "🌧️";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "❄️";
        if (code >= 95) return "⛈️";
        return "🌡️";
    }

    private static String text(int code) {
        if (code == 0) return "Céu limpo";
        if (code == 1) return "Poucas nuvens";
        if (code == 2) return "Parcialmente nublado";
        if (code == 3) return "Nublado";
        if (code == 45 || code == 48) return "Neblina";
        if (code >= 51 && code <= 57) return "Garoa";
        if (code >= 61 && code <= 67) return "Chuva";
        if (code >= 71 && code <= 77) return "Neve";
        if (code >= 80 && code <= 82) return "Pancadas de chuva";
        if (code == 85 || code == 86) return "Neve";
        if (code >= 95) return "Trovoadas";
        return "";
    }
}
