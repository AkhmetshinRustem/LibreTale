package org.libretale.reader;

import android.content.*;
import android.net.*;
import android.net.nsd.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

final class NearbySync {
    static final String ENABLED="nearby_enabled";
    private static final String TYPE="_libretale._tcp.";
    interface Ui {
        void status(int message);
        void confirm(String code,CompletableFuture<Boolean> answer);
    }
    final ReaderApplication app;
    final SharedPreferences prefs,devices;
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService io=Executors.newFixedThreadPool(4);
    final ConnectivityManager cm;
    final NsdManager nsd;
    private SyncIdentity identity;
    private volatile Window window;
    private Ui ui;
    private boolean watching;
    private Runnable job;
    private long lastScan;
    int status;
    private final Runnable expire=() -> {
        if(pairing()) { stop(); show(R.string.near_timeout); }
        if(job!=null) finishJob();
        if(ui==null) stop();
        else if(window==null) start(false);
    };
    private final Runnable trigger=() -> {
        if(!pairing() && enabled() && !peers().isEmpty()) {
            now();
            if(ui==null && job==null) main.postDelayed(expire,18000);
        }
    };

    NearbySync(ReaderApplication app) {
        this.app=app;
        prefs=app.getSharedPreferences("reader",0);
        devices=app.getSharedPreferences("paired_devices",0);
        cm=app.getSystemService(ConnectivityManager.class);
        nsd=app.getSystemService(NsdManager.class);
    }
    boolean enabled(){return prefs.getBoolean(ENABLED,false);}
    boolean pairing(){return window!=null && window.pair;}
    Set<String> peers(){ return new TreeSet<>(devices.getStringSet("peers",Collections.emptySet())); }
    void show(int message){status=message; if(ui!=null)ui.status(message);}
    void attach(Ui owner) {
        ui=owner;
        if(!enabled() || peers().isEmpty())return;
        SyncJob.configure(app,true);
        watch();
        if(window==null) start(false);
        else if(SystemClock.elapsedRealtime()-lastScan>60000)window.scan();
    }
    void detach(Ui owner) {
        if(ui!=owner)return;
        ui=null;
        unwatch();
        if(pairing())status=R.string.near_cancelled;
        if(pairing() || job==null) stop();
    }
    void configure() {
        stop();
        unwatch();
        finishJob();
        status=0;
        boolean active=enabled() && !peers().isEmpty();
        SyncJob.configure(app,active);
        if(active && ui!=null) { watch(); start(false); }
    }
    void forget(String key) {
        Set<String> set=peers();
        set.remove(key);
        devices.edit().putStringSet("peers",set).remove(key).remove("name/"+key).apply();
        configure();
    }
    void pair() {
        if(!enabled() || ui==null)return;
        finishJob();
        stop();
        start(true);
        if(pairing())main.postDelayed(expire,90000);
    }
    void cancelPair() { if(pairing())configure(); }
    void now() {
        if(!enabled() || peers().isEmpty() || pairing())return;
        if(window==null) start(false); else {
            if(window.scan!=null)window.scan.end();
            window.scan();
        }
    }
    void changed() {
        if(!enabled() || peers().isEmpty() || pairing())return;
        if(ui==null && (cm.isActiveNetworkMetered() || wifi()==null ||
                app.getSystemService(PowerManager.class).isPowerSaveMode() ||
                app.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)<=15))return;
        main.removeCallbacks(trigger);
        main.postDelayed(trigger,2000);
    }
    boolean background(Runnable done) {
        if(!enabled() || peers().isEmpty() || pairing() || wifi()==null || cm.isActiveNetworkMetered())return false;
        job=done;
        now();
        main.removeCallbacks(expire);
        main.postDelayed(expire,20000);
        return true;
    }
    void cancelBackground(Runnable done) {
        if(job!=done)return;
        job=null;
        if(ui==null) stop();
    }
    private void finishJob(){
        Runnable d=job; job=null;
        if(d!=null)d.run();
    }
    private Network wifi() {
        Network n=cm.getActiveNetwork();
        NetworkCapabilities caps=cm.getNetworkCapabilities(n);
        return caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? n : null;
    }
    private final ConnectivityManager.NetworkCallback callback=new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { refresh(); }
        @Override public void onLost(Network n) { refresh(); }
        void refresh() {
            if(ui==null || !enabled() || !watching)return;
            if(window!=null && window.network.equals(wifi()))return;
            stop(); start(false);
        }
    };
    private void watch() {
        if(watching)return;
        try { cm.registerDefaultNetworkCallback(callback,main); watching=true; }
        catch(RuntimeException ignored) {}
    }
    private void unwatch() {
        if(watching)cm.unregisterNetworkCallback(callback);
        watching=false;
    }
    private void stop() {
        main.removeCallbacks(trigger);
        main.removeCallbacks(expire);
        Window w=window; window=null;
        if(w!=null)w.close();
    }
    private void start(boolean pair) {
        if(window!=null || !enabled() || (!pair && peers().isEmpty()))return;
        Network network=wifi();
        if(network==null){show(R.string.near_wifi);return;}
        Window w=new Window(network,pair);
        window=w;
        show(pair?R.string.near_wait:R.string.near_search);
        io.execute(w::listen);
    }
    private synchronized SyncIdentity identity() throws Exception {
        if(identity==null)identity=new SyncIdentity();
        return identity;
    }
    private <T> T onMain(Callable<T> call)throws Exception {
        FutureTask<T> task=new FutureTask<>(call);
        main.post(task);
        return task.get(8,TimeUnit.SECONDS);
    }
    private final class Window implements NsdManager.RegistrationListener {
        final Network network;
        final boolean pair;
        final Set<String> allowed=peers();
        final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
        volatile SSLServerSocket listener;
        SSLContext tls;
        String label;
        boolean registered;
        Scan scan;
        volatile CompletableFuture<Boolean> approval;
        Window(Network n,boolean pair){this.network=n; this.pair=pair;}
        void listen() {
            try {
                SyncIdentity me=identity();
                tls=me.context(allowed,pair);
                label=(pair?"LTpair-":"LTsync-")+me.id.substring(0,16);
                LinkProperties properties=cm.getLinkProperties(network);
                InetAddress local=null;
                if(properties!=null)for(LinkAddress addr:properties.getLinkAddresses())
                    if(addr.getAddress() instanceof Inet4Address) {local=addr.getAddress();break;}
                if(local==null)throw new IOException();
                SSLServerSocket server=(SSLServerSocket)tls.getServerSocketFactory().createServerSocket(0,4,local);
                listener=server;
                server.setNeedClientAuth(true);
                server.setEnabledProtocols(new String[]{"TLSv1.3"});
                main.post(this::register);
                while(window==this) {
                    SSLSocket s=(SSLSocket)server.accept();
                    if(window!=this || sockets.size()>=2) {s.close();continue;}
                    sockets.add(s);
                    io.execute(() -> exchange(s,null));
                }
            } catch(Exception e){failed();}
            finally { closeQuietly(listener); }
        }
        void register() {
            if(window!=this)return;
            try {
                NsdServiceInfo info=new NsdServiceInfo();
                info.setServiceName(label);
                info.setServiceType(TYPE);
                info.setPort(listener.getLocalPort());
                if(Build.VERSION.SDK_INT>=33)info.setNetwork(network);
                nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,this);
                registered=true;
                scan();
            } catch(RuntimeException e){failed();}
        }
        void failed() {
            main.post(() -> {if(window==this){stop(); finishJob();show(R.string.near_error);}});
        }
        public void onServiceRegistered(NsdServiceInfo info){}
        public void onRegistrationFailed(NsdServiceInfo info,int code){failed();}
        public void onServiceUnregistered(NsdServiceInfo info){}
        public void onUnregistrationFailed(NsdServiceInfo info,int code){}
        void scan() {
            if(window!=this || !registered || scan!=null)return;
            lastScan=SystemClock.elapsedRealtime();
            show(pair?R.string.near_wait:R.string.near_search);
            Scan run=new Scan(); scan=run;
            try {
                nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,run);
                main.postDelayed(run::end,pair?89000:12000);
            }catch(RuntimeException e){scan=null;show(R.string.near_error);}
        }
        void close() {
            if(scan!=null)scan.end();
            if(registered)try{nsd.unregisterService(this);}catch(RuntimeException ignored){}
            if(approval!=null)approval.complete(false);
            closeQuietly(listener);
            for(Socket s:sockets)io.execute(() -> closeQuietly(s));
        }
        class Scan implements NsdManager.DiscoveryListener {
            final Queue<NsdServiceInfo> pending=new ArrayDeque<>();
            final Set<String> seen=new HashSet<>();
            boolean resolving;
            void end(){
                if(scan!=this)return;
                scan=null;
                try{nsd.stopServiceDiscovery(this);}catch(RuntimeException ignored){}
                if(window==Window.this && status==R.string.near_search)show(R.string.near_idle);
            }
            public void onDiscoveryStarted(String type){}
            public void onDiscoveryStopped(String type){}
            public void onStartDiscoveryFailed(String type,int code){main.post(this::end);}
            public void onStopDiscoveryFailed(String type,int code){}
            public void onServiceLost(NsdServiceInfo info){}
            public void onServiceFound(NsdServiceInfo info){main.post(() -> {
                if(scan!=this || window!=Window.this)return;
                String remote=info.getServiceName();
                if(!remote.matches((pair?"LTpair-":"LTsync-")+"[a-f0-9]{16}") || label.equals(remote))return;
                if(pair && label.compareTo(remote)>0)return;
                if(!pair && allowed.stream().noneMatch(k -> k.startsWith(remote.substring(7))))return;
                if(seen.size()>=32 || !seen.add(remote))return;
                pending.add(info); resolve();
            });}
            void resolve(){
                if(scan!=this || resolving || pending.isEmpty())return;
                resolving=true;
                try {nsd.resolveService(pending.remove(),new NsdManager.ResolveListener(){
                    public void onResolveFailed(NsdServiceInfo s,int code){main.post(() -> {resolving=false;resolve();});}
                    public void onServiceResolved(NsdServiceInfo info){main.post(() -> {
                        resolving=false;
                        if(scan!=Scan.this || window!=Window.this)return;
                        io.execute(() -> connect(info));
                        resolve();
                    });}
                });}catch(RuntimeException e){resolving=false;resolve();}
            }
        }
        void connect(NsdServiceInfo info) {
            if(window!=this || sockets.size()>=3)return;
            InetAddress host=info.getHost();
            if(!(host instanceof Inet4Address) || host.isLoopbackAddress() || host.isMulticastAddress())return;
            LinkProperties links=cm.getLinkProperties(network);
            if(links==null || links.getRoutes().stream().noneMatch(r->!r.hasGateway() && r.matches(host)))return;
            Socket raw=new Socket();
            sockets.add(raw);
            try {
                network.bindSocket(raw);
                raw.connect(new InetSocketAddress(host,info.getPort()),3500);
                SSLSocket s=(SSLSocket)tls.getSocketFactory().createSocket(raw,host.getHostAddress(),info.getPort(),true);
                sockets.add(s);
                exchange(s,info.getServiceName().substring(7));
            } catch(Exception ignored) {}
            finally {sockets.remove(raw);closeQuietly(raw);}
        }

        void exchange(SSLSocket s,String expected) {
            try {
                if(window!=this)return;
                s.setSoTimeout(8000);
                s.setEnabledProtocols(new String[]{"TLSv1.3"});
                s.startHandshake();
                String peer=SyncIdentity.fingerprint((X509Certificate)s.getSession().getPeerCertificates()[0]);
                if(window!=this || (expected!=null && !peer.startsWith(expected)))return;
                if(!pair && (!allowed.contains(peer) || !enabled()))return;
                DataInputStream in=new DataInputStream(s.getInputStream());
                DataOutputStream out=new DataOutputStream(s.getOutputStream());
                out.writeInt(pair?1701:1702);out.flush();
                if(in.readInt()!=(pair?1701:1702))return;
                if(pair) { confirm(peer,s,in,out); return; }
                // If both endpoints discover at once, serialize imports on the main thread.
                ReaderSync data=onMain(() -> {
                    if(window!=this || !enabled())throw new IOException();
                    return new ReaderSync(app.libraryStore(),prefs);
                });
                out.writeUTF(data.accountId());out.flush();
                if(!data.accountId().equals(in.readUTF()))throw new IOException();
                byte[] local=data.encode();
                byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(local);
                out.write(digest);out.flush();
                byte[] other=new byte[digest.length];
                in.readFully(other);
                if (!Arrays.equals(digest,other)) {
                    String remote;
                    if(expected!=null) {
                        send(out,local);
                        remote=receive(in);
                    }else{
                        remote=receive(in);
                        send(out,local);
                    }
                    data.mergeRemote(remote);
                    onMain(() -> {
                        if(window!=this || !enabled() || !peers().contains(peer) || !data.accountCurrent())throw new IOException();
                        data.applyAutomatic(app.openBook());
                        return true;
                    });
                }
                out.writeBoolean(true);out.flush();
                if(in.readBoolean())main.post(() -> {
                    if(window!=this)return;
                    devices.edit().putLong(peer,System.currentTimeMillis()).apply();
                    show(R.string.near_done);
                });
            } catch(Exception e) {
                if(pair && approval!=null || !pair && expected!=null)main.post(() -> {
                    if(window!=this)return;
                    if(pair)configure();
                    if(status!=R.string.near_done)show(R.string.near_error);
                });
            } finally { sockets.remove(s);closeQuietly(s); }
        }
        void confirm(String peer,SSLSocket s,DataInputStream in,DataOutputStream out)throws Exception {
            String first=identity.id.compareTo(peer)<0?identity.id:peer;
            String second=first.equals(peer)?identity.id:peer;
            byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest((first+second).getBytes(StandardCharsets.US_ASCII));
            String digits=String.format(Locale.ROOT,"%012d",(java.nio.ByteBuffer.wrap(hash).getLong()&Long.MAX_VALUE)%1000000000000L);
            String code=digits.substring(0,4)+"  "+digits.substring(4,8)+"  "+digits.substring(8);
            CompletableFuture<Boolean> answer=new CompletableFuture<>();
            if(!onMain(() -> {
                if(window!=this || ui==null || approval!=null)return false;
                approval=answer;
                ui.confirm(code,answer);
                return true;
            }))return;
            s.setSoTimeout(90000);
            boolean ok=answer.get(90,TimeUnit.SECONDS);
            out.writeBoolean(ok);out.flush();
            boolean accepted=ok && in.readBoolean();
            if(accepted) {out.writeUTF(Build.MODEL);out.flush();}
            String model=accepted?in.readUTF().replaceAll("[^\\p{L}\\p{N} ._-]","").trim():"";
            main.post(() -> {
                if(window!=this || ui==null)return;
                if(accepted){
                    Set<String> ids=peers();ids.add(peer);
                    devices.edit().putStringSet("peers",ids).putString("name/"+peer,model.substring(0,Math.min(48,model.length()))).apply();
                }
                configure();
                show(accepted?R.string.near_paired:R.string.near_cancelled);
            });
        }
    }
    private static void closeQuietly(Closeable c) {
        if(c!=null)try{c.close();}catch(IOException ignored){}
    }
    private static void send(DataOutputStream out,byte[] bytes)throws IOException {
        out.writeInt(bytes.length);out.write(bytes);out.flush();
    }
    private static String receive(DataInputStream in)throws IOException {
        int size=in.readInt();
        if(size<=0 || size>ReaderSync.MAX)throw new IOException();
        byte[] bytes=new byte[size];in.readFully(bytes);
        return new String(bytes,StandardCharsets.UTF_8);
    }
}
