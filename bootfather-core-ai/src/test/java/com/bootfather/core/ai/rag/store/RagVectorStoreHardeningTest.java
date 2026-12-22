package com.bootfather.core.ai.rag.store;

import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P1-6 权限感知 RAG 向量存储加固单元测试：
 * <ul>
 *   <li>SQL LIKE 通配符转义（防止角色名含 {@code _} / {@code %} 造成越权匹配）；</li>
 *   <li>PgVectorStoreAdapter 强制拼接 {@code vector_dims(c.embedding) = ?} 防止混合维度崩溃；</li>
 *   <li>双库向量适配器均 INNER JOIN {@code bf_rag_knowledge_base} 过滤已停用/已删除知识库。</li>
 * </ul>
 */
class RagVectorStoreHardeningTest {

    private final RagAccessEvaluator accessEvaluator = new RagAccessEvaluator();

    @Test
    @DisplayName("RagSqlAccessFilterBuilder escapes LIKE wildcards and qualifies columns with c. alias")
    void sqlFilterEscapesLikeWildcardsAndQualifiesColumns() {
        AuthSubject subject = new AuthSubject(
                401L, "eng_lead", "研发主管", 0L, 101L, Set.of(101L),
                List.of("DEPT_MANAGER", "AUDITOR%1!X"), List.of("ai:rag:read"),
                DataScopeLevel.DEPT_AND_CHILDREN, "WEB"
        );

        RagSqlAccessFilterBuilder.SqlFilterClause clause = RagSqlAccessFilterBuilder.build(
                subject, List.of(7001L), accessEvaluator);

        assertThat(clause.whereSql())
                .contains("c.tenant_id = ? AND c.deleted = 0")
                .contains("c.kb_id IN (?)")
                .contains("c.visibility_scope = 'PUBLIC'")
                .contains("kb.visibility_scope = 'PUBLIC'")
                .contains("LIKE ? ESCAPE '!'");
        assertThat(clause.params())
                .contains("%,DEPT!_MANAGER,%")
                .contains("%,AUDITOR!%1!!X,%");
    }

    @Test
    @DisplayName("PgVectorStoreAdapter filters mixed vector dimensions and joins active non-deleted knowledge bases")
    @SuppressWarnings("unchecked")
    void pgVectorStoreEnforcesDimensionMatchAndActiveKbJoin() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        PgVectorStoreAdapter adapter = new PgVectorStoreAdapter(jdbcTemplate, accessEvaluator);
        AuthSubject subject = new AuthSubject(
                402L, "fin_staff", "财务专员", 0L, 102L, Set.of(102L),
                List.of("STAFF_MEMBER"), List.of("ai:rag:read"), DataScopeLevel.SELF_ONLY, "WEB"
        );

        float[] queryVec = new float[256];
        queryVec[0] = 1.0f;
        adapter.searchAuthorized(subject, queryVec, "报销规范", List.of(7002L), 5);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sqlCaptor.capture(), any(RowMapper.class), argsCaptor.capture());

        assertThat(sqlCaptor.getValue())
                .contains("FROM bf_rag_chunk c")
                .contains("INNER JOIN bf_rag_knowledge_base kb ON kb.id = c.kb_id "
                        + "AND kb.deleted = 0 AND kb.status = 'ACTIVE'")
                .contains("AND vector_dims(c.embedding) = ?");
        assertThat(argsCaptor.getValue()).contains(256);
    }

    @Test
    @DisplayName("JdbcCosineVectorStoreAdapter joins active non-deleted knowledge bases and uses c.id cursor")
    @SuppressWarnings("unchecked")
    void jdbcCosineStoreEnforcesActiveKbJoin() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        JdbcCosineVectorStoreAdapter adapter = new JdbcCosineVectorStoreAdapter(jdbcTemplate, accessEvaluator);
        AuthSubject subject = new AuthSubject(
                402L, "fin_staff", "财务专员", 0L, 102L, Set.of(102L),
                List.of("STAFF_MEMBER"), List.of("ai:rag:read"), DataScopeLevel.SELF_ONLY, "WEB"
        );

        float[] queryVec = new float[256];
        queryVec[0] = 1.0f;
        adapter.searchAuthorized(subject, queryVec, "报销规范", null, 5);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sqlCaptor.capture(), any(RowMapper.class), any(Object[].class));

        assertThat(sqlCaptor.getValue())
                .contains("FROM bf_rag_chunk c")
                .contains("INNER JOIN bf_rag_knowledge_base kb ON kb.id = c.kb_id "
                        + "AND kb.deleted = 0 AND kb.status = 'ACTIVE'")
                .contains("ORDER BY c.id DESC LIMIT ?");
    }
}
