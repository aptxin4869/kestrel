package dev.kestrel.errors;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class ErrorFingerprint {
    private static final Pattern HEX = Pattern.compile("0x[0-9a-fA-F]+");
    private static final Pattern UUID_VALUE = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}");
    private static final Pattern NUMBER = Pattern.compile("\\b\\d+\\b");

    private ErrorFingerprint() {}

    public static String of(UUID projectId, String type, String message, List<ErrorContracts.Frame> frames) {
        String top = frames.stream().filter(frame -> Boolean.TRUE.equals(frame.inApp())).findFirst()
                .map(frame -> frame.file() + ":" + frame.function()).orElse("");
        String normalized = NUMBER.matcher(UUID_VALUE.matcher(HEX.matcher(message).replaceAll("?"))
                .replaceAll("?")).replaceAll("?");
        String input = "v1\u0000" + projectId + "\u0000" + type + "\u0000" + normalized + "\u0000" + top;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
