package top.hcode.hoj.manager.oj.ai;

import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import java.util.List;

/** Server-created only; HTTP controllers bind the plain Upload DTO. */
final class KnowledgePdfUpload extends KnowledgeDTO.Upload {
    final byte[] source;
    final String sourceName, sourceHash;
    private final String mode;
    final int pages;
    final List<Integer> emptyPages;
    final String layout;
    private final boolean asyncStaging;

    KnowledgePdfUpload(KnowledgeDTO.Upload metadata, byte[] source, String name, KnowledgeDTO.PdfText parsed) {
        this(metadata, source, name, parsed, metadata.isOcr() ? "OCR" : "NATIVE", false);
    }

    KnowledgePdfUpload(KnowledgeDTO.Upload metadata, byte[] source, String name, KnowledgeDTO.PdfText parsed, String mode) {
        this(metadata, source, name, parsed, mode, false);
    }

    private KnowledgePdfUpload(KnowledgeDTO.Upload metadata, byte[] source, String name, KnowledgeDTO.PdfText parsed, String mode, boolean asyncStaging) {
        this.source = source; this.sourceName = name; this.sourceHash = RagServiceClient.hash(source);
        this.mode = mode;
        this.asyncStaging = asyncStaging;
        this.pages = parsed.getPages(); this.emptyPages = parsed.getEmptyPages();
        this.layout = parsed.getLayout() == null ? null : parsed.getLayout().toString();
        setRequestId(metadata.getRequestId()); setExpectedRevision(metadata.getExpectedRevision());
        setTitle(metadata.getTitle()); setVisibility(metadata.getVisibility()); setFormat("pdf"); setContent(parsed.getContent());
        setReviewFirst(metadata.isReviewFirst());
        setOcr("OCR".equals(mode) || "OCR_REVIEWED".equals(mode));
        setReviewedOcr("OCR_REVIEWED".equals(mode));
        setReviewedPdf("NATIVE_REVIEWED".equals(mode) || "OCR_REVIEWED".equals(mode));
    }

    static KnowledgePdfUpload stagedAsync(KnowledgeDTO.Upload metadata, byte[] source, String name) {
        KnowledgeDTO.PdfText placeholder = new KnowledgeDTO.PdfText();
        placeholder.setPages(0);
        placeholder.setEmptyPages(java.util.Collections.emptyList());
        placeholder.setContent("");
        return new KnowledgePdfUpload(metadata, source, name, placeholder, metadata.isOcr() ? "OCR" : "NATIVE", true);
    }

    boolean isAsyncStaging() { return asyncStaging; }

    String emptyPagesValue() {
        StringBuilder value = new StringBuilder();
        for (Integer page : emptyPages) { if (value.length() > 0) value.append(','); value.append(page); }
        return value.toString();
    }
    String extractionMode() { return mode; }
}
