package top.hcode.hoj.verdict;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 可信信号摘要。仅在“同一尝试 + 同一结果”判定中用于重放/冲突比对，
 * 不参与下一轮基线与当前裁决的等值比较。
 *
 * 组成口径（按状态分支选择证据，最终统一做 SHA-256）：
 * 1. 恒定段：status 与 score；
 * 2. 测试点段：按 seq 升序（seq 为空排后，再按 caseId）串联每点的
 *    seq/caseId/status/time/memory/score/groupNum/signal；
 * 3. 展示错误（PE）：追加失败测试点 seq 集合，避免仅凭整题状态相同而误判重放；
 * 4. 编译错误（CE）/运行错误（RE）：追加 error_message 规范化指纹
 *    （去 CR、逐行去首尾空白、合并连续空白、截断后取 SHA-256）。
 */
public final class VerdictDigest {

    private static final int ERROR_FINGERPRINT_LIMIT = 4096;

    private VerdictDigest() {
    }

    public static String of(int status, Integer score, String errorMessage, List<VerdictCaseResult> cases) {
        StringBuilder raw = new StringBuilder(256);
        raw.append("status=").append(status).append("|score=").append(score == null ? "-" : score);
        List<VerdictCaseResult> ordered = order(cases);
        if (!ordered.isEmpty()) {
            raw.append("|cases=");
            for (VerdictCaseResult item : ordered) {
                raw.append(item.getSeq() == null ? "-" : item.getSeq()).append(':')
                        .append(item.getCaseId() == null ? "-" : item.getCaseId()).append(':')
                        .append(item.getStatus()).append(':')
                        .append(item.getTime() == null ? "-" : item.getTime()).append(':')
                        .append(item.getMemory() == null ? "-" : item.getMemory()).append(':')
                        .append(item.getScore() == null ? "-" : item.getScore()).append(':')
                        .append(item.getGroupNum() == null ? "-" : item.getGroupNum()).append(':')
                        .append(item.getSignal() == null ? "-" : item.getSignal()).append(';');
            }
        }
        if (status == VerdictStatus.PRESENTATION_ERROR) {
            raw.append("|peSeq=");
            for (VerdictCaseResult item : ordered) {
                if (item.getStatus() != VerdictStatus.ACCEPTED) {
                    raw.append(item.getSeq() == null ? "-" : item.getSeq()).append(',');
                }
            }
        }
        if (status == VerdictStatus.COMPILE_ERROR || status == VerdictStatus.RUNTIME_ERROR) {
            raw.append("|error=").append(errorFingerprint(errorMessage));
        }
        return sha256(raw.toString());
    }

    /** error_message 规范化指纹：消除行尾差异与空白抖动，保留语义内容。 */
    public static String errorFingerprint(String errorMessage) {
        if (errorMessage == null || errorMessage.isEmpty()) {
            return "-";
        }
        String normalized = errorMessage.replace("\r\n", "\n").replace('\r', '\n').replaceAll("[ \t\u00a0]+", " ").trim();
        if (normalized.length() > ERROR_FINGERPRINT_LIMIT) {
            normalized = normalized.substring(0, ERROR_FINGERPRINT_LIMIT);
        }
        return sha256(normalized);
    }

    public static String sha256(String text) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                String part = Integer.toHexString(b & 0xff);
                if (part.length() == 1) {
                    hex.append('0');
                }
                hex.append(part);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static List<VerdictCaseResult> order(List<VerdictCaseResult> cases) {
        if (cases == null || cases.isEmpty()) {
            return Collections.emptyList();
        }
        List<VerdictCaseResult> ordered = new ArrayList<>(cases);
        Collections.sort(ordered, new Comparator<VerdictCaseResult>() {
            @Override
            public int compare(VerdictCaseResult left, VerdictCaseResult right) {
                Integer a = left.getSeq();
                Integer b = right.getSeq();
                if (a == null && b == null) {
                    return compareLong(left.getCaseId(), right.getCaseId());
                }
                if (a == null) {
                    return 1;
                }
                if (b == null) {
                    return -1;
                }
                int bySeq = a.compareTo(b);
                return bySeq != 0 ? bySeq : compareLong(left.getCaseId(), right.getCaseId());
            }
        });
        return ordered;
    }

    private static int compareLong(Long left, Long right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        return left.compareTo(right);
    }
}
