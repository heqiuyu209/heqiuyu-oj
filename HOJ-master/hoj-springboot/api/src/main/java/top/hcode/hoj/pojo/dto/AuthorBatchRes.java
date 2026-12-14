package top.hcode.hoj.pojo.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

@Data
public class AuthorBatchRes implements Serializable {
    private static final long serialVersionUID = 1L;

    private boolean ok;
    private String message;
    private String compileErrors;
    private int passed;
    private int total;
    private long maxStdTimeMs;
    private long maxStdMemoryKb;
    private Mismatch mismatch;
    private List<GeneratedCase> generatedCases;

    @Data
    public static class Mismatch implements Serializable {
        private static final long serialVersionUID = 1L;
        private String seed;
        private String input;
        private String bruteOutput;
        private String stdOutput;
    }

    @Data
    public static class GeneratedCase implements Serializable {
        private static final long serialVersionUID = 1L;
        private String name;
        private String input;
        private String output;
        private boolean sample;
        private long stdTimeMs;
        private long stdMemoryKb;
    }
}
