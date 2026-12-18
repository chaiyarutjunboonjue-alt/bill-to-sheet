package com.billtosheet.web;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Validates uploads by declared mime type AND magic bytes (the declared type can be spoofed). */
public final class ImageSniffer {

    public static final List<String> ALLOWED_MIME_TYPES = List.of("image/png", "image/jpeg", "image/webp", "image/gif");

    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};

    private ImageSniffer() {}

    /** @return detected mime type, or null if the content is not a supported image */
    public static String sniff(byte[] b) {
        if (b.length >= 8 && Arrays.equals(Arrays.copyOf(b, 8), PNG)) return "image/png";
        if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) return "image/jpeg";
        if (b.length >= 12 && ascii(b, 0, 4).equals("RIFF") && ascii(b, 8, 4).equals("WEBP")) return "image/webp";
        if (b.length >= 6 && (ascii(b, 0, 6).equals("GIF87a") || ascii(b, 0, 6).equals("GIF89a"))) return "image/gif";
        return null;
    }

    private static String ascii(byte[] b, int off, int len) {
        return new String(b, off, len, StandardCharsets.US_ASCII);
    }
}
