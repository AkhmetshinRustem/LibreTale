package org.libretale.reader;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.widget.TextView;
import android.os.*;
import android.util.LruCache;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.*;

final class RadioExtras {
    private static final Handler main = new Handler(Looper.getMainLooper());
    static final ExecutorService metadata = Executors.newSingleThreadExecutor();
    private static final LruCache<String,Bitmap> logos = new LruCache<>(8);
    private static volatile int generation;

    static String title(byte[] block) {
        String text = new String(block,StandardCharsets.UTF_8);
        if (text.indexOf('\uFFFD') >= 0) text = new String(block,Charset.forName("windows-1251"));
        int start = text.indexOf("StreamTitle='");
        if (start < 0) return "";
        int end = text.indexOf("';",start+13);
        if (end < 0) return "";
        String value = text.substring(start+13,end).replaceAll("\\p{Cntrl}"," ").trim();
        return value.length() <= 512 ? value : "";
    }

    // Request one bounded ICY metadata interval. Never store the audio bytes.
    static String readTitle(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)new URL(address).openConnection();
        try {
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(6000);
            connection.setRequestProperty("Icy-MetaData","1");
            connection.setRequestProperty("User-Agent","LibreTale/"+BuildConfig.VERSION_NAME);
            int offset = connection.getHeaderFieldInt("icy-metaint",0);
            if (offset <= 0 || offset > 131072) return "";
            try (DataInputStream in = new DataInputStream(connection.getInputStream())) {
                byte[] scratch = new byte[8192];
                for (int i=0;i<offset;i+=scratch.length) in.readFully(scratch,0,Math.min(offset-i,scratch.length));
                byte[] block = new byte[16*in.readUnsignedByte()];
                in.readFully(block);
                return title(block);
            }
        } finally { connection.disconnect(); }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("radio_browser",0); }

    static JSONArray songs(Context c) {
        try { return new JSONArray(prefs(c).getString("songs","[]")); }
        catch (JSONException invalid) { return new JSONArray(); }
    }

    static void heard(Context c,String station,String song) {
        JSONArray previous = songs(c), list = new JSONArray();
        JSONObject last = previous.optJSONObject(0);
        if (last != null && song.equals(last.optString("song")) && station.equals(last.optString("station"))
                && System.currentTimeMillis()-last.optLong("time")<300000) return;
        try {
            list.put(new JSONObject().put("song",song).put("station",station).put("time",System.currentTimeMillis()));
            for (int i=0;i<Math.min(99,previous.length());i++) list.put(previous.get(i));
            prefs(c).edit().putString("songs",list.toString()).apply();
        } catch (JSONException ignored) {}
    }

    static void clearLogos() {
        generation++;
        logos.evictAll();
    }

    static void removeOldFiles(Context c) {
        fetch.execute(() -> {
            File dir = new File(c.getCacheDir(),"logos");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) if (file.isFile()) file.delete();
                dir.delete();
            }
        });
    }

    private static final ExecutorService fetch = Executors.newSingleThreadExecutor();

    static void stopped() { generation++; }

    static void started(Context context,String key) {
        Context app = context.getApplicationContext();
        if (key == null || !key.matches("[0-9a-f-]{36}") || !prefs(app).getBoolean("logos",false)) return;
        int ticket = ++generation;
        fetch.execute(() -> {
            if (ticket != generation || !prefs(app).getBoolean("logos",false) || logos.get(key)!=null) return;
            try {
                String address = RadioBrowser.details(key,"","").get("favicon");
                if (address==null || !address.startsWith("https://") || address.length()>2048
                        || ticket != generation || !prefs(app).getBoolean("logos",false)) return;
                Bitmap bitmap = download(address);
                if (bitmap==null || ticket != generation || !prefs(app).getBoolean("logos",false)) return;
                main.post(() -> {
                    if (ticket!=generation || !prefs(app).getBoolean("logos",false)) return;
                    logos.put(key,bitmap);
                    if (RadioService.changed!=null) RadioService.changed.run();
                });
            } catch (IOException | RuntimeException ignored) {}
        });
    }

    static void logo(TextView view,RadioCatalog.Station station,int side) {
        String key = station.uuid;
        view.setTag(key);
        if (key.isEmpty() || !prefs(view.getContext()).getBoolean("logos",false)) return;
        Bitmap hit = logos.get(key);
        if (hit != null) display(view,hit,side);
    }

    private static void display(TextView view,Bitmap bitmap,int side) {
        BitmapDrawable drawable = new BitmapDrawable(view.getResources(),bitmap);
        drawable.setBounds(0,0,side,side);
        view.setCompoundDrawablesRelative(drawable,null,null,null);
    }

    private static Bitmap download(String address) throws IOException {
        URL url = new URL(address);
        if (url.getUserInfo()!=null || url.getPort()!=-1 && url.getPort()!=443) return null;
        for (InetAddress ip : InetAddress.getAllByName(url.getHost()))
            if (ip.isAnyLocalAddress() || ip.isSiteLocalAddress() || ip.isLoopbackAddress()
                    || ip.isLinkLocalAddress() || ip.isMulticastAddress()) return null;
        HttpURLConnection connection = (HttpURLConnection)url.openConnection();
        MediaUsage.enterRadio();
        try {
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4500);
            connection.setReadTimeout(4500);
            if (connection.getResponseCode()!=200) return null;
            try (InputStream in=connection.getInputStream(); ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                for(int n;(n=in.read(buf))>0;) {
                    if (bytes.size()+n>524288) return null;
                    bytes.write(buf,0,n);
                }
                byte[] data = bytes.toByteArray();
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data,0,data.length,options);
                if (options.outWidth<1 || options.outHeight<1 || options.outWidth>4096 || options.outHeight>4096) return null;
                options.inJustDecodeBounds=false;
                options.inSampleSize=1;
                while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize > 128) options.inSampleSize*=2;
                return BitmapFactory.decodeByteArray(data,0,data.length,options);
            }
        } finally { connection.disconnect(); MediaUsage.leaveRadio(); }
    }
}
