package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KnowledgeJobManagerDeletedVersionTest {
    private static PlatformTransactionManager noopTx() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return tx;
    }

    @Test
    void processOneMarksDeletedIngestJobDoneWithoutCallingRag() {
        long nowMs = System.currentTimeMillis();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RagServiceClient rag = mock(RagServiceClient.class);
        when(rag.configured()).thenReturn(true);

        Map<String, Object> job = new HashMap<>();
        job.put("id", 11L);
        job.put("document_id", "0123456789abcdef0123456789abcdef");
        job.put("version", 1);
        job.put("operation", "INGEST");
        job.put("state", "RUNNING");
        job.put("lease_token", "tok-1");
        job.put("lease_until", new Timestamp(nowMs + 60_000L));

        Map<String, Object> version = new HashMap<>();
        version.put("title", "t");
        version.put("format", "markdown");
        version.put("content_hash", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        version.put("content", "body");
        version.put("state", "DELETED");
        when(jdbc.queryForMap(contains("FROM knowledge_version v JOIN knowledge_document d"),
                eq(job.get("document_id")), eq(1)))
                .thenReturn(version);
        when(jdbc.queryForList(contains("SELECT id FROM knowledge_document WHERE id=? FOR UPDATE"),
                eq(job.get("document_id"))))
                .thenReturn(Collections.singletonList(Collections.singletonMap("id", job.get("document_id"))));
        when(jdbc.queryForList(contains("SELECT * FROM knowledge_job WHERE id=? FOR UPDATE"),
                eq(11L)))
                .thenReturn(Collections.singletonList(job));

        KnowledgeJobManager manager = new KnowledgeJobManager() {
            @Override
            public Map<String, Object> claim() {
                return job;
            }

            @Override
            protected long now() {
                return nowMs;
            }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "transactions", noopTx());
        ReflectionTestUtils.setField(manager, "index", rag);

        assertTrue(manager.processOne());
        verify(rag, never()).ingest(any());
        verify(jdbc).update(contains("UPDATE knowledge_job SET state='DONE'"), any(Timestamp.class), eq(11L));
    }

    @Test
    void extractedMarksJobDoneWhenVersionIsDeleted() {
        long nowMs = System.currentTimeMillis();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Map<String, Object> job = new HashMap<>();
        job.put("id", 22L);
        job.put("document_id", "abcdef0123456789abcdef0123456789");
        job.put("version", 2);
        job.put("operation", "EXTRACT");
        job.put("state", "RUNNING");
        job.put("lease_token", "tok-2");
        job.put("lease_until", new Timestamp(nowMs + 60_000L));

        when(jdbc.queryForList(contains("SELECT * FROM knowledge_job WHERE id=? FOR UPDATE"), eq(22L)))
                .thenReturn(Collections.singletonList(job));
        when(jdbc.queryForList(contains("SELECT state FROM knowledge_document WHERE id=?"), eq(job.get("document_id"))))
                .thenReturn(Collections.singletonList(Collections.singletonMap("state", "ACTIVE")));
        when(jdbc.queryForList(contains("SELECT state FROM knowledge_version WHERE document_id=? AND version=?"),
                eq(job.get("document_id")), eq(2)))
                .thenReturn(Collections.singletonList(Collections.singletonMap("state", "DELETED")));

        KnowledgeJobManager manager = new KnowledgeJobManager() {
            @Override
            protected long now() {
                return nowMs;
            }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "transactions", noopTx());

        manager.extracted(job, "parsed", 1, "", null);
        verify(jdbc, never()).update(contains("SET content=?"), any(), any(), any(), any());
        verify(jdbc).update(contains("UPDATE knowledge_job SET state='DONE'"), any(Timestamp.class), eq(22L));
    }
}
