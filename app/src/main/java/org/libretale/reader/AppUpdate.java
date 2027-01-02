package org.libretale.reader;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.MediaStore;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class AppUpdate {
    static final String REPO = "AkhmetshinRustem/LibreTale";
    final String version, notes, url, digest;
    final long length;

    static AppUpdate latest() throws Exception {
        HttpURLConnection connection = open("https://api.github.com/repos/"+REPO+"/releases/latest");
        try (InputStream input = connection.getInputStream()) {
            return new AppUpdate(new JSONObject(readText(input,1024*1024)));
        } finally { connection.disconnect(); }
    }

    static String readText(InputStream input,int max) throws IOException {
        if (input==null) throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n;(n=input.read(buffer))!=-1;) {
            if (bytes.size()+n>max) throw new IOException();
            bytes.write(buffer,0,n);
        }
        return bytes.toString("UTF-8");
    }

    AppUpdate(JSONObject release) throws Exception {
        version = release.getString("tag_name").replaceFirst("^v","");
        if (!version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}") || release.optBoolean("draft")
                || release.optBoolean("prerelease")) throw new IOException();
        String body = release.optString("body","");
        int split = body.indexOf("## Русский");
        notes = (split<0 ? body : "ru".equals(AppLanguage.locale().getLanguage())
                ? body.substring(split+"## Русский".length()) : body.substring(0,split)).replace("## English","")
                .replace("### ","").replace("**","").trim();
        JSONArray files = release.getJSONArray("assets");
        String name = "LibreTale-"+version+".apk";
        JSONObject apk = null;
        for(int i=0;i<files.length();i++) if(name.equals(files.getJSONObject(i).optString("name"))) apk=files.getJSONObject(i);
        if (apk==null) throw new IOException();
        url = apk.getString("browser_download_url");
        if (!url.equals("https://github.com/"+REPO+"/releases/download/v"+version+"/"+name)) throw new IOException();
        digest = apk.optString("digest","");
        length = apk.getLong("size");
        if (length<1 || length>256L*1024*1024) throw new IOException();
    }

    boolean newer(String installed) {
        String[] a = version.split("\\."), b = installed.split("\\.");
        for (int i=0;i<3;i++) {
            int delta = Integer.parseInt(a[i])-Integer.parseInt(b[i]);
            if (delta!=0) return delta>0;
        }
        return false;
    }

    private static HttpURLConnection open(String address) throws IOException {
        HttpURLConnection http = (HttpURLConnection)new URL(address).openConnection();
        http.setConnectTimeout(12000);
        http.setReadTimeout(30000);
        http.setRequestProperty("User-Agent","LibreTale/"+BuildConfig.VERSION_NAME);
        return http;
    }

    Uri download(Context app,java.util.function.IntConsumer progress) throws Exception {
        File file = File.createTempFile("upgrade-",".apk",app.getCacheDir());
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            HttpURLConnection connection = open(url);
            try (InputStream input = connection.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[65536];
                long received=0;
                int previous=-1;
                for (int n;(n=input.read(buffer))!=-1;) {
                    if (Thread.currentThread().isInterrupted() || (received+=n)>length) throw new IOException();
                    sha.update(buffer,0,n);
                    out.write(buffer,0,n);
                    int percent=(int)(100*received/length);
                    if (previous!=percent) progress.accept(previous=percent);
                }
                if (received!=length) throw new IOException();
            } finally { connection.disconnect(); }
            StringBuilder hex = new StringBuilder("sha256:");
            for(byte b:sha.digest()) hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if (!digest.isEmpty() && !hex.toString().equalsIgnoreCase(digest)) throw new SecurityException();
            PackageManager pm=app.getPackageManager();
            PackageInfo incoming=pm.getPackageArchiveInfo(file.getPath(),PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo current=pm.getPackageInfo(app.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
            if (incoming==null || !current.packageName.equals(incoming.packageName)
                    || !version.equals(incoming.versionName) || incoming.getLongVersionCode()<=current.getLongVersionCode()
                    || incoming.signingInfo==null || current.signingInfo==null
                    || !Arrays.equals(incoming.signingInfo.getApkContentsSigners(),current.signingInfo.getApkContentsSigners()))
                throw new SecurityException();
            ContentResolver resolver=app.getContentResolver();
            ContentValues row=new ContentValues();
            row.put(MediaStore.Downloads.DISPLAY_NAME,"LibreTale-"+version+".apk");
            row.put(MediaStore.Downloads.MIME_TYPE,"application/vnd.android.package-archive");
            row.put(MediaStore.Downloads.IS_PENDING,1);
            Uri uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,row);
            if (uri==null) throw new IOException();
            try {
                try (InputStream in=new FileInputStream(file);OutputStream out=resolver.openOutputStream(uri)) {
                    byte[] buf=new byte[65536];
                    for(int n;(n=in.read(buf))!=-1;) out.write(buf,0,n);
                }
                row.clear();
                row.put(MediaStore.Downloads.IS_PENDING,0);
                if (resolver.update(uri,row,null,null)!=1) throw new IOException();
            } catch(Exception error) {
                resolver.delete(uri,null,null);
                throw error;
            }
            return uri;
        } finally { file.delete(); }
    }
}
