package top.hcode.hoj.judge.learning;

import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import top.hcode.hoj.util.Constants;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ReplayDiff {
    private static final int CASE_OUTPUT_BYTES = 4096;
    private static final int DETAIL_BYTES = 256 * 1024;
    private static final int DETAIL_METADATA_BYTES = 512;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final ObjectMapper mapper;
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private int storedBytes;
    private int count;
    private long actualBytes;
    private long expectedBytes;
    private boolean allWa = true;
    private boolean truncated;

    ReplayDiff(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    void add(int seq, Long caseId, JSONObject result, Path expectedFile, String expectedMd5)
            throws IOException, NoSuchAlgorithmException, Stale {
        Integer status = result.getInt("status");
        String output = result.getStr("output");
        byte[] actual = output == null ? null : output.getBytes(StandardCharsets.UTF_8);
        Expected expected = expected(expectedFile, expectedMd5, actual);
        count++;
        expectedBytes += expected.bytes;
        actualBytes += actual == null ? 0 : actual.length;
        boolean wa = Constants.Judge.STATUS_WRONG_ANSWER.getStatus().equals(status);
        allWa &= wa && actual != null;
        boolean caseTruncated = expected.bytes > CASE_OUTPUT_BYTES || (actual != null && actual.length > CASE_OUTPUT_BYTES);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("seq", seq);
        detail.put("caseId", caseId);
        detail.put("status", status);
        detail.put("expected", utf8Preview(expected.preview));
        detail.put("actual", actual == null ? null : utf8Preview(actual));
        detail.put("expectedBytes", expected.bytes);
        detail.put("actualBytes", actual == null ? null : actual.length);
        detail.put("firstDifferenceByte", expected.firstDifference);
        detail.put("truncated", caseTruncated);
        if (Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus().equals(status)) {
            detail.put("rule", "presentation_error");
        } else if (wa && actual != null && actual.length == 0 && expected.bytes > 0) {
            detail.put("rule", "no_output");
        }
        int size = mapper.writeValueAsBytes(detail).length + 1;
        if (storedBytes + size <= DETAIL_BYTES - DETAIL_METADATA_BYTES) {
            cases.add(detail);
            storedBytes += size;
        } else {
            truncated = true;
        }
        truncated |= caseTruncated;
    }

    Map<String, Object> detail() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("cases", cases);
        result.put("caseCount", count);
        result.put("truncated", truncated);
        long smaller = Math.min(actualBytes, expectedBytes);
        long larger = Math.max(actualBytes, expectedBytes);
        if (count > 0 && allWa && smaller > 0 && (larger - 1) / 10 >= smaller) {
            result.put("hint", "suspect_format_or_wrong_approach");
        }
        return result;
    }

    private static Expected expected(Path file, String md5, byte[] actual)
            throws IOException, NoSuchAlgorithmException, Stale {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        ByteArrayOutputStream preview = new ByteArrayOutputStream(CASE_OUTPUT_BYTES + 1);
        byte[] buffer = new byte[8192];
        long length = 0;
        Long first = null;
        try (InputStream stream = Files.newInputStream(file)) {
            int size;
            while ((size = stream.read(buffer)) != -1) {
                digest.update(buffer, 0, size);
                preview.write(buffer, 0, Math.min(size, CASE_OUTPUT_BYTES + 1 - preview.size()));
                if (first == null && actual != null) {
                    for (int i = 0; i < size; i++) {
                        long offset = length + i;
                        if (offset >= actual.length || actual[(int) offset] != buffer[i]) {
                            first = offset;
                            break;
                        }
                    }
                }
                length += size;
            }
        }
        if (!hex(digest.digest()).equalsIgnoreCase(md5)) {
            throw new Stale("output_md5_mismatch");
        }
        if (first == null && actual != null && length < actual.length) {
            first = length;
        }
        return new Expected(length, preview.toByteArray(), first);
    }

    private static String utf8Preview(byte[] data) {
        int limit = Math.min(CASE_OUTPUT_BYTES, data.length);
        while (limit > 0 && limit < data.length && (data[limit] & 0xc0) == 0x80) {
            limit--;
        }
        return new String(data, 0, limit, StandardCharsets.UTF_8);
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            chars[2 * i] = HEX[(bytes[i] & 0xff) >>> 4];
            chars[2 * i + 1] = HEX[bytes[i] & 15];
        }
        return new String(chars);
    }

    private static final class Expected {
        final long bytes;
        final byte[] preview;
        final Long firstDifference;

        Expected(long bytes, byte[] preview, Long firstDifference) {
            this.bytes = bytes;
            this.preview = preview;
            this.firstDifference = firstDifference;
        }
    }

    static final class Stale extends Exception {
        Stale(String reason) {
            super(reason);
        }
    }
}
