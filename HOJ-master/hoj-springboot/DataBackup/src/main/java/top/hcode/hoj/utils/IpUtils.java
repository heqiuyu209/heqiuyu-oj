package top.hcode.hoj.utils;

import lombok.extern.slf4j.Slf4j;

import javax.servlet.http.HttpServletRequest;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

@Slf4j(topic = "hoj")
public class IpUtils {

    public static String getUserIpAddr(HttpServletRequest request) {
        if (request == null) {
            return "";
        }
        try {
            String remoteAddr = normalize(request.getRemoteAddr());
            if (!isTrustedProxy(remoteAddr)) {
                return remoteAddr;
            }
            String realIp = normalize(request.getHeader("X-Real-IP"));
            if (isValidIpLiteral(realIp)) {
                return realIp;
            }
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.trim().isEmpty()) {
                String[] parts = xff.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = normalize(parts[i]);
                    if (isValidIpLiteral(candidate) && !isTrustedProxy(candidate)) {
                        return candidate;
                    }
                }
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = normalize(parts[i]);
                    if (isValidIpLiteral(candidate)) {
                        return candidate;
                    }
                }
            }
            return remoteAddr;
        } catch (Exception e) {
            log.error("用户ip获取异常------->{}", e.getMessage());
            return "";
        }
    }

    public static String getServiceIp() {
        try {
            InetAddress address = InetAddress.getLocalHost();
            return address != null ? address.getHostAddress() : null;
        } catch (UnknownHostException e) {
            log.error("本地ip获取异常---------->{}", e.getMessage());
            return null;
        }
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String ip = raw.trim();
        if (ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            return "";
        }
        if (ip.startsWith("::ffff:") && ip.length() > 7) {
            ip = ip.substring(7);
        }
        if ("0:0:0:0:0:0:0:1".equals(ip) || "::1".equals(ip)) {
            return "127.0.0.1";
        }
        return ip;
    }

    private static boolean isValidIpLiteral(String ip) {
        if (ip == null || ip.isEmpty() || ip.length() > 64) {
            return false;
        }
        if (ip.indexOf('.') >= 0) {
            String[] parts = ip.split("\\.", -1);
            if (parts.length != 4) {
                return false;
            }
            for (String p : parts) {
                if (p.isEmpty() || p.length() > 3) return false;
                int v = 0;
                for (int i = 0; i < p.length(); i++) {
                    char c = p.charAt(i);
                    if (c < '0' || c > '9') return false;
                    v = v * 10 + (c - '0');
                }
                if (v > 255) return false;
            }
            return true;
        }
        if (ip.indexOf(':') < 0) {
            return false;
        }
        for (int i = 0; i < ip.length(); i++) {
            char c = ip.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == ':';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTrustedProxy(String ip) {
        if (!isValidIpLiteral(ip)) {
            return false;
        }
        if ("127.0.0.1".equals(ip) || "::1".equals(ip)) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(ip);
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()) {
                return true;
            }
            if (addr instanceof Inet4Address) {
                byte[] b = addr.getAddress();
                int first = b[0] & 0xff;
                int second = b[1] & 0xff;
                if (first == 100 && second >= 64 && second <= 127) {
                    return true;
                }
            }
        } catch (UnknownHostException ignored) {
            return false;
        }
        return false;
    }
}
