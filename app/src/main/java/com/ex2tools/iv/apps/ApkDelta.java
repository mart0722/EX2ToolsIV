package com.ex2tools.iv.apps;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/**
 * Reconstructs a patched APK from a gzip-compressed "SHUBER-APK-DELTA1"
 * stream. The stream contains SHA-256 hashes and sizes of the source and the
 * target APK, followed by literal and source-copy operations. Each operation
 * is validated before it is applied, and the reconstructed file is verified
 * against the target hash.
 */
public final class ApkDelta {

    private static final byte[] MAGIC =
            "SHUBER-APK-DELTA1".getBytes(StandardCharsets.US_ASCII);
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int OP_LITERAL = 'A';
    private static final int OP_COPY = 'C';
    private static final int OP_END = 'E';
    private static final long MAX_TARGET_SIZE = 256L * 1024L * 1024L;

    private ApkDelta() {
    }

    /**
     * @param encoded gzip-compressed delta stream (for example, an asset)
     * @param source  factory APK used as the base for the delta
     * @param target  output file; it is deleted if reconstruction fails
     */
    public static void apply(InputStream encoded, File source, File target)
            throws Exception {
        File sourceCanonical = source.getCanonicalFile();
        File targetCanonical = target.getCanonicalFile();
        if (sourceCanonical.equals(targetCanonical)) {
            throw new IOException("Source and output must differ");
        }

        boolean finished = false;
        BufferedInputStream buffered = new BufferedInputStream(encoded);
        buffered.mark(2);
        int first = buffered.read();
        int second = buffered.read();
        buffered.reset();
        InputStream delta = (first == 0x1f && second == 0x8b)
                ? new GZIPInputStream(buffered) : buffered;

        try (DataInputStream in = new DataInputStream(delta);
             RandomAccessFile base = new RandomAccessFile(source, "r")) {
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IOException("Unsupported APK delta");
            }

            byte[] sourceHash = new byte[32];
            byte[] targetHash = new byte[32];
            in.readFully(sourceHash);
            in.readFully(targetHash);
            long sourceSize = in.readLong();
            long targetSize = in.readLong();

            if (source.length() != sourceSize) {
                throw new IOException("Unsupported factory APK size");
            }
            if (targetSize <= 0 || targetSize > MAX_TARGET_SIZE) {
                throw new IOException("Unsupported target APK size");
            }
            if (!MessageDigest.isEqual(sha256(source), sourceHash)) {
                throw new IOException("Factory APK does not match delta");
            }

            MessageDigest outputDigest = digest();
            byte[] buffer = new byte[BUFFER_SIZE];
            long written = 0;

            try (OutputStream out = new BufferedOutputStream(
                    new FileOutputStream(target))) {
                while (true) {
                    int operation = in.readUnsignedByte();
                    if (operation == OP_END) {
                        break;
                    }
                    if (operation != OP_LITERAL && operation != OP_COPY) {
                        throw new IOException("Unknown delta operation");
                    }

                    long sourceOffset = 0;
                    if (operation == OP_COPY) {
                        sourceOffset = in.readLong();
                    }
                    int length = in.readInt();
                    if (length <= 0 || length > targetSize - written) {
                        throw new IOException("Invalid APK delta bounds");
                    }
                    if (operation == OP_COPY) {
                        if (sourceOffset < 0 || sourceOffset > sourceSize - length) {
                            throw new IOException("Invalid APK delta bounds");
                        }
                        base.seek(sourceOffset);
                    }

                    int remaining = length;
                    while (remaining > 0) {
                        int chunk = Math.min(remaining, BUFFER_SIZE);
                        if (operation == OP_COPY) {
                            base.readFully(buffer, 0, chunk);
                        } else {
                            in.readFully(buffer, 0, chunk);
                        }
                        out.write(buffer, 0, chunk);
                        outputDigest.update(buffer, 0, chunk);
                        remaining -= chunk;
                    }
                    written += length;
                }
            }

            if (written != targetSize || in.read() != -1) {
                throw new IOException("Reconstructed APK size mismatch");
            }
            if (!MessageDigest.isEqual(outputDigest.digest(), targetHash)) {
                throw new IOException("Reconstructed APK checksum mismatch");
            }
            finished = true;
        } finally {
            if (!finished && target.exists() && !target.delete()) {
                // Best effort: the caller still sees the original exception.
            }
        }
    }

    private static byte[] sha256(File file) throws IOException {
        MessageDigest digest = digest();
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = new java.io.FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return digest.digest();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
