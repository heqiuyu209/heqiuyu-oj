package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Component
public class PlanningData {
    @Autowired ObjectMapper json;
    public String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("无法保存训练数据", e); }
    }
    public Map<String,Object> decode(Object value) {
        try { return json.readValue((String)value, new TypeReference<Map<String,Object>>(){}); }
        catch (Exception e) { throw new IllegalStateException("训练数据格式错误", e); }
    }
    public static String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return org.apache.commons.codec.binary.Hex.encodeHexString(bytes);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    static int number(Object value) { return ((Number)value).intValue(); }
    static long millis(Object value) { return ((Number)value).longValue(); }
    public static Map<String,Object> fields(Object... pairs) {
        Map<String,Object> result = new LinkedHashMap<>();
        for (int i=0; i<pairs.length; i+=2) result.put((String)pairs[i],pairs[i+1]);
        return result;
    }
    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> rows(Map<String,Object> map, String field) {
        return (List<Map<String,Object>>)map.get(field);
    }
    static ObjectiveException conflict(String message) { return new ObjectiveException(409,message); }
}
