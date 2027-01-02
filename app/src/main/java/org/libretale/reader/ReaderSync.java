package org.libretale.reader;

import android.content.*;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** One shared document per library account. No audio, credentials or service URLs. */
final class ReaderSync {
    static final int CREATE = 81, OPEN = 82;
    private final String prefix, account;
    private final String server,name;

    String accountId() { return account; }

    boolean accountCurrent() {
        return server.equals(prefs.getString("address","")) && name.equals(prefs.getString("name",""));
    }
    private final JSONObject local = new JSONObject(), favorites = new JSONObject();
    private final Map<String,Object> updates = new HashMap<>();
    private final Set<String> favoriteSet = new HashSet<>();
    private final SharedPreferences prefs;
    private final LibraryStore store;
    static final int MAX = 8*1024*1024;

    ReaderSync(LibraryStore store,SharedPreferences prefs) throws Exception {
        this.store=store;
        this.prefs=prefs;
        server=prefs.getString("address",""); name=prefs.getString("name","");
        String identity=server+"\n"+name;
        account=android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(identity.getBytes(StandardCharsets.UTF_8)),android.util.Base64.NO_WRAP);
        prefix=(prefs.getBoolean("legacy_position",!prefs.contains("accounts")) ? "position/"+server
                : "playback/"+server+"/"+name)+"/";
        Map<String,Object> values=store.metrics();
        for (String key:new TreeSet<>(values.keySet())) {
            if (server.isEmpty() || !key.startsWith(prefix) || !key.endsWith("/track")) continue;
            String base=key.substring(0,key.length()-6);
            if (base.length()<=prefix.length()) continue;
            String id=base.substring(prefix.length());
            long time=store.getLong(base+"/updated",store.getLong(base+"/pausedAt",0));
            local.put(id,new JSONObject().put("at",time).put("track",store.getLong(key,0))
                    .put("position",store.getLong(base+"/position",0)));
        }
        for (String fav:prefs.getStringSet("radio_favorites",Collections.emptySet()))
            favorites.put(fav,1L);
        for (Map.Entry<String,?> e:prefs.getAll().entrySet()) if (e.getKey().startsWith("fav_sync/"))
            favorites.put(e.getKey().substring(9),e.getValue());
    }

    private static String read(ContentResolver resolver,Uri uri) throws Exception {
        try (InputStream input=resolver.openInputStream(uri)) { return AppUpdate.readText(input,MAX); }
    }

    static void valid(String key,long timestamp) throws IOException {
        if(key.isEmpty() || key.length()>2048 || key.contains("\n") || key.contains("\r") ||
                timestamp<0 || timestamp>System.currentTimeMillis()+86400000L) throw new IOException();
    }

    void merge(ContentResolver resolver,Uri uri,boolean create) throws Exception {
        String original = create ? "" : read(resolver,uri);
        if (!create) mergeRemote(original);
        byte[] bytes=encode();
        if(!create && !original.equals(read(resolver,uri))) throw new IOException();
        try {
            write(resolver,uri,bytes);
        } catch (IOException failure) {
            if (!create) {
                try { write(resolver,uri,original.getBytes(StandardCharsets.UTF_8)); }
                catch (IOException restore) { failure.addSuppressed(restore); }
            }
            throw failure;
        }
    }

    void mergeRemote(String original) throws Exception {
        {
            JSONObject remote = new JSONObject(original);
            if(!"LibreTale/1".equals(remote.optString("format")) || !account.equals(remote.optString("account")))
                throw new IOException();
            JSONObject positions=remote.getJSONObject("positions");
            for(Iterator<String> it=positions.keys();it.hasNext();) {
                String id=it.next();
                JSONObject item=positions.getJSONObject(id);
                long timestamp=item.getLong("at");
                valid(id,timestamp);
                int track=item.getInt("track"), position=item.getInt("position");
                if(track<0 || track>100000 || position<0) throw new IOException();
                if(!local.has(id) || timestamp>local.getJSONObject(id).getLong("at")) {
                    String base=prefix+id;
                    updates.put(base+"/track",(long)track);
                    updates.put(base+"/position",(long)position);
                    updates.put(base+"/meterDone",0L);
                    updates.put(base+"/pausedAt",timestamp);
                    updates.put(base+"/updated",timestamp);
                    local.put(id,item);
                }
            }
            JSONObject remoteFav=remote.getJSONObject("favorites");
            for(Iterator<String> it=remoteFav.keys();it.hasNext();) {
                String key=it.next();
                long value=remoteFav.getLong(key);
                valid(key,Math.abs(value));
                if(Math.abs(value)>Math.abs(favorites.optLong(key))) favorites.put(key,value);
            }
        }
    }

    byte[] encode() throws Exception {
        favoriteSet.clear();
        for(Iterator<String> it=favorites.keys();it.hasNext();) {
            String key=it.next();
            if(favorites.getLong(key)>0) favoriteSet.add(key);
        }
        JSONObject sorted=new JSONObject();
        TreeSet<String> keys=new TreeSet<>();
        for(Iterator<String> it=favorites.keys();it.hasNext();)keys.add(it.next());
        for(String key:keys)sorted.put(key,favorites.getLong(key));
        byte[] bytes=new JSONObject().put("format","LibreTale/1").put("account",account)
                .put("positions",local).put("favorites",sorted).toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX) throw new IOException();
        return bytes;
    }

    void applyAutomatic(String activeBook) throws Exception {
        if (!updates.isEmpty()) {
            Map<String,Object> snapshot=new HashMap<>(updates);
            updates.keySet().removeIf(key -> {
                String base=key.substring(0,key.lastIndexOf('/'));
                return base.equals(activeBook) || store.getLong(base+"/updated",-1) >= (long)snapshot.get(base+"/updated");
            });
            if (!updates.isEmpty()) store.updateMetrics(updates);
        }
        Set<String> current=new HashSet<>(prefs.getStringSet("radio_favorites",Collections.emptySet()));
        SharedPreferences.Editor editor=prefs.edit();
        for(Iterator<String> it=favorites.keys();it.hasNext();) {
            String key=it.next();
            long time=favorites.getLong(key);
            if(Math.abs(time)<=Math.abs(prefs.getLong("fav_sync/"+key,0))) continue;
            if(time>0) current.add(key); else current.remove(key);
            editor.putLong("fav_sync/"+key,time);
        }
        editor.putStringSet("radio_favorites",current).apply();
    }

    private static void write(ContentResolver resolver,Uri uri,byte[] bytes) throws IOException {
        try (OutputStream output=resolver.openOutputStream(uri,"wt")) {
            if(output==null) throw new IOException();
            output.write(bytes);
        }
    }

    void apply() {
        if(!updates.isEmpty())store.updateMetrics(updates);
        SharedPreferences.Editor editor=prefs.edit().putStringSet("radio_favorites",favoriteSet);
        for(Iterator<String> it=favorites.keys();it.hasNext();) {
            String key=it.next();
            editor.putLong("fav_sync/"+key,favorites.optLong(key));
        }
        editor.apply();
    }

    int books(){return local.length();}
    int stations(){return favoriteSet.size();}
}
