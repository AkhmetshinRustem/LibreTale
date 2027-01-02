package org.libretale.reader;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.net.Socket;
import java.util.*;
import javax.net.ssl.*;

/** One non-exportable signing key per installation. Pairing connections may only exchange confirmation. */
final class SyncIdentity extends X509ExtendedKeyManager {
    private static final String ALIAS = "libretale-device-v1";
    final String id;
    private final X509Certificate cert;
    private final PrivateKey key;

    SyncIdentity() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC","AndroidKeyStore");
            g.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                    .setCertificateNotAfter(new Date(4102444800000L)).build());
            g.generateKeyPair();
        }
        key = (PrivateKey)ks.getKey(ALIAS,null);
        cert = (X509Certificate)ks.getCertificate(ALIAS);
        id = fingerprint(cert);
    }

    static String fingerprint(X509Certificate c) throws CertificateException {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(c.getPublicKey().getEncoded());
            StringBuilder s=new StringBuilder();
            for(byte b:digest) s.append(String.format(Locale.ROOT,"%02x",b&255));
            return s.toString();
        } catch (GeneralSecurityException e) { throw new CertificateException(e); }
    }

    SSLContext context(Set<String> trusted,boolean pairing) throws Exception {
        SSLContext tls=SSLContext.getInstance("TLSv1.3");
        X509TrustManager verifier=new X509TrustManager() {
            private void verify(X509Certificate[] chain) throws CertificateException {
                if(chain==null || chain.length!=1) throw new CertificateException();
                X509Certificate c=chain[0];
                c.checkValidity();
                try { c.verify(c.getPublicKey()); }
                catch(GeneralSecurityException e) { throw new CertificateException(e); }
                String remote=fingerprint(c);
                if(id.equals(remote) || (!pairing && !trusted.contains(remote))) throw new CertificateException();
            }
            public void checkClientTrusted(X509Certificate[] chain,String type)throws CertificateException { verify(chain); }
            public void checkServerTrusted(X509Certificate[] chain,String type)throws CertificateException { verify(chain); }
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
        };
        tls.init(new KeyManager[]{this},new TrustManager[]{verifier},null);
        return tls;
    }

    public PrivateKey getPrivateKey(String alias){return key;}
    public X509Certificate[] getCertificateChain(String alias){return new X509Certificate[]{cert};}
    public String[] getClientAliases(String type,Principal[] p){return new String[]{ALIAS};}
    public String[] getServerAliases(String type,Principal[] p){return "EC".equals(type)?new String[]{ALIAS}:null;}
    public String chooseClientAlias(String[] types,Principal[] p,Socket s){return ALIAS;}
    public String chooseServerAlias(String type,Principal[] p,Socket s){return "EC".equals(type)?ALIAS:null;}
    public String chooseEngineClientAlias(String[] types,Principal[] p,SSLEngine e){return ALIAS;}
    public String chooseEngineServerAlias(String type,Principal[] p,SSLEngine e){return chooseServerAlias(type,p,null);}
}
