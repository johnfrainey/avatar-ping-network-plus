// Run with JDK 21 source-file mode. Passwords arrive only via the environment.
import java.io.File;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.util.Arrays;

class CheckSigningKey {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Keystore path required");
        char[] storePassword = System.getenv("STORE_PASSWORD").toCharArray();
        char[] keyPassword = System.getenv("KEY_PASSWORD").toCharArray();
        try {
            // Probe the actual format (JKS or PKCS12). Unlike keytool -certreq,
            // getKey checks the supplied key password even for PKCS12.
            KeyStore store = KeyStore.getInstance(new File(args[0]), storePassword);
            String alias = System.getenv("KEY_ALIAS");
            if (alias == null || alias.isEmpty()) alias = "upload";
            if (!(store.getKey(alias, keyPassword) instanceof PrivateKey)
                    || store.getCertificateChain(alias) == null
                    || store.getCertificateChain(alias).length == 0) {
                throw new IllegalArgumentException("Private signing key and certificate required");
            }
        } finally {
            Arrays.fill(storePassword, '\0');
            Arrays.fill(keyPassword, '\0');
        }
    }
}
