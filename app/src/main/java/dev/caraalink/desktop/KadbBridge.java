package dev.caraalink.desktop;

import com.flyfishxu.kadb.Kadb;
import com.flyfishxu.kadb.cert.KadbCert;
import com.flyfishxu.kadb.shell.AdbShellResponse;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLException;

import kotlin.Pair;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.jvm.functions.Function2;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.CoroutineScope;

/**
 * Thin Java wrapper around Kadb (compiled with a newer Kotlin than this app uses), so the app's
 * Kotlin compiler never has to read its newer Kotlin metadata. Only plain Java types cross this
 * boundary. Wireless debugging of the phone itself is the only target: callers pass loopback or
 * the phone's own address, never a user-supplied shell command.
 */
public final class KadbBridge {

    public static final String IDENTITY_FILE = "direct-adb-key.pem";
    private static final String CLIENT_NAME = "AutoDeck";
    /** Ten years: a pair that silently expires would force re-pairing at the worst moment. */
    private static final long CERT_VALIDITY_MS = 10L * 365 * 24 * 3600 * 1000;

    private static File configuredFile;

    private KadbBridge() {}

    public static final class ShellResult {
        public final String output;
        public final String errorOutput;
        public final int exitCode;

        ShellResult(String output, String errorOutput, int exitCode) {
            this.output = output;
            this.errorOutput = errorOutput;
            this.exitCode = exitCode;
        }
    }

    /** Sanitised failure reason; library exception messages may contain pairing material. */
    public static final class AdbException extends IOException {
        public final String reason;
        public final String stage;

        AdbException(String stage, String reason) {
            super("[" + stage + "/" + reason + "]");
            this.stage = stage;
            this.reason = reason;
        }
    }

    private static synchronized void configure(File keyFile) {
        if (configuredFile != null && configuredFile.equals(keyFile)) return;
        if (keyFile.getParentFile() != null) keyFile.getParentFile().mkdirs();
        if (keyFile.exists() && loadIdentity(keyFile)) {
            configuredFile = keyFile;
            return;
        }
        generateIdentity(keyFile);
        configuredFile = keyFile;
    }

    private static boolean loadIdentity(File keyFile) {
        try (DataInputStream in = new DataInputStream(new FileInputStream(keyFile))) {
            int certLen = in.readInt();
            int keyLen = in.readInt();
            if (certLen <= 0 || certLen > 32768 || keyLen <= 0 || keyLen > 32768) return false;
            byte[] cert = new byte[certLen];
            byte[] key = new byte[keyLen];
            in.readFully(cert);
            in.readFully(key);
            KadbCert.INSTANCE.set(cert, key);
            return true;
        } catch (Throwable e) {
            keyFile.delete();
            return false;
        }
    }

    private static void generateIdentity(File keyFile) {
        clearCertMemory();
        Pair<byte[], byte[]> pair = KadbCert.INSTANCE.get(
                2048,
                "AutoDeck", "AutoDeck", "AutoDeck", "AutoDeck", "AutoDeck", "AutoDeck",
                System.currentTimeMillis() + CERT_VALIDITY_MS,
                new BigInteger(64, new SecureRandom())
        );
        byte[] cert = pair.getFirst();
        byte[] key = pair.getSecond();
        File tmp = new File(keyFile.getParentFile(), keyFile.getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(tmp))) {
            out.writeInt(cert.length);
            out.writeInt(key.length);
            out.write(cert);
            out.write(key);
            out.flush();
        } catch (IOException e) {
            tmp.delete();
            throw new IllegalStateException("couldn't save the ADB key", e);
        }
        if (!tmp.renameTo(keyFile)) {
            tmp.delete();
            throw new IllegalStateException("couldn't save the ADB key");
        }
    }

    private static void clearCertMemory() {
        try {
            for (String name : new String[]{"cert", "key"}) {
                Field field = KadbCert.class.getDeclaredField(name);
                field.setAccessible(true);
                field.set(null, new byte[0]);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean hasIdentity(File keyFile) {
        return keyFile.exists() && keyFile.length() > 64;
    }

    public static synchronized void forget(File keyFile) {
        keyFile.delete();
        new File(keyFile.getParentFile(), keyFile.getName() + ".tmp").delete();
        clearCertMemory();
        configuredFile = null;
    }

    public static void pair(File keyFile, String host, int port, String code) throws AdbException {
        try {
            configure(keyFile);
        } catch (Throwable e) {
            throw classify("identity", e);
        }
        final String h = host;
        final int p = port;
        final String c = code;
        try {
            BuildersKt.runBlocking(
                    (CoroutineContext) EmptyCoroutineContext.INSTANCE,
                    new Function2<CoroutineScope, Continuation<? super Unit>, Object>() {
                        @Override
                        public Object invoke(CoroutineScope scope, Continuation<? super Unit> cont) {
                            return Kadb.Companion.pair(h, p, c, CLIENT_NAME, cont);
                        }
                    }
            );
        } catch (Throwable e) {
            throw classify("pair", e);
        }
    }

    public static ShellResult shell(
            File keyFile, String host, int port, String command, int connectTimeoutMs, int socketTimeoutMs
    ) throws AdbException {
        try {
            configure(keyFile);
        } catch (Throwable e) {
            throw classify("identity", e);
        }
        Kadb kadb = null;
        try {
            kadb = Kadb.Companion.create(host, port, connectTimeoutMs, socketTimeoutMs);
            AdbShellResponse response = kadb.shell(command);
            return new ShellResult(response.getOutput(), response.getErrorOutput(), response.getExitCode());
        } catch (Throwable e) {
            throw classify("shell", e);
        } finally {
            if (kadb != null) {
                try {
                    kadb.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static AdbException classify(String stage, Throwable error) {
        return new AdbException(stage, reasonOf(stage, error));
    }

    private static String reasonOf(String stage, Throwable error) {
        int depth = 0;
        Throwable cursor = error;
        boolean pairStage = "pair".equals(stage);
        while (cursor != null && depth++ < 8) {
            String cls = cursor.getClass().getName();
            String msg = cursor.getMessage() == null ? "" : cursor.getMessage();
            String lower = msg.toLowerCase(Locale.ROOT);
            if (cursor instanceof SocketTimeoutException || cursor instanceof TimeoutException || lower.contains("etimedout")) {
                return "TIMEOUT";
            }
            if (cursor instanceof NoRouteToHostException || lower.contains("enetunreach") || lower.contains("ehostunreach")) {
                return "UNREACHABLE";
            }
            if (cursor instanceof ConnectException || lower.contains("econnrefused")) {
                return "REFUSED";
            }
            if (lower.contains("could not exchange peer info") || lower.contains("exchanging message wasn't successful")) {
                return "PAIR_REJECTED";
            }
            if (lower.contains("sslv3_alert_certificate_unknown") || lower.contains("certificate_unknown")) {
                return "NOT_PAIRED";
            }
            if (cls.contains("SSLProtocolException") || cls.contains("SSLHandshakeException") || cursor instanceof SSLException) {
                return pairStage ? "PAIR_REJECTED" : "NOT_PAIRED";
            }
            if (cls.contains("AdbAuthException") || lower.contains("authentication required")) {
                return "NOT_PAIRED";
            }
            if (cursor instanceof SocketException || cursor instanceof EOFException) {
                return pairStage ? "PAIR_REJECTED" : "NOT_PAIRED";
            }
            if (cursor instanceof NoClassDefFoundError || cursor instanceof ClassNotFoundException) {
                return "NOCLASS:" + msg;
            }
            cursor = cursor.getCause();
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return "IO:" + error.getClass().getSimpleName() + ">" + root.getClass().getSimpleName();
    }
}
