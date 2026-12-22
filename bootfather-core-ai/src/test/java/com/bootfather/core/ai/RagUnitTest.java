package com.bootfather.core.ai;

import com.bootfather.core.ai.rag.embedding.DeterministicHashEmbeddingProvider;
import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.model.RagVisibilityScope;
import com.bootfather.core.ai.rag.model.TextChunk;
import com.bootfather.core.ai.rag.parse.DocumentTextExtractor;
import com.bootfather.core.ai.rag.parse.SemanticTextChunker;
import com.bootfather.core.ai.rag.store.HybridRrfLexicalReranker;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.context.TenantContext;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Stage 5 权限感知 RAG 核心算法单元测试（语义切片、PDFBox 真 PDF 解析、256 维确定性向量化、RBAC 访问裁决矩阵）。
 */
class RagUnitTest {

    private final DocumentTextExtractor textExtractor = new DocumentTextExtractor();
    private final SemanticTextChunker textChunker = new SemanticTextChunker();
    private final DeterministicHashEmbeddingProvider embeddingProvider = new DeterministicHashEmbeddingProvider();
    private final RagAccessEvaluator accessEvaluator = new RagAccessEvaluator();

    @Test
    @DisplayName("SemanticTextChunker splits on paragraph/sentence boundaries with overlap and ordered indices")
    void semanticChunkerSplitsAndPreservesOverlap() {
        String longDoc = """
                BootFather Stage 5 implements permission-aware enterprise RAG architecture. Every vector chunk carries tenant, department, visibility scope, and owner metadata.

                When an engineer from Department 101 runs a search, SQL-level WHERE clauses exclude Department 102 documents before cosine ranking ever occurs. This guarantees zero cross-department leakage even under adversarial queries.

                For PostgreSQL deployments, native pgvector cosine distance runs directly inside the database engine. For MySQL 8 and domestic Xinchuang databases, BootFather seamlessly routes to the JDBC cosine engine without changing a single line of business code.
                """;

        List<TextChunk> chunks = textChunker.chunk(longDoc, 220, 50);

        assertThat(chunks).hasSizeGreaterThanOrEqualTo(3);
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
            assertThat(chunks.get(i).content()).isNotBlank();
            assertThat(chunks.get(i).content().length()).isLessThanOrEqualTo(220);
            assertThat(chunks.get(i).tokenCount()).isPositive();
        }
        // Adjacent chunks share overlapping boundary text so cross-sentence facts survive chunking
        String tailOfFirst = chunks.get(0).content().substring(chunks.get(0).content().length() - 20).trim();
        assertThat(chunks.get(1).content()).contains(tailOfFirst);
        assertThat(textChunker.chunk("   ")).isEmpty();
    }

    @Test
    @DisplayName("DocumentTextExtractor parses real PDFBox-generated PDF and UTF-8 text/md/json files cleanly")
    void documentTextExtractorHandlesRealPdfAndTextFormats() throws Exception {
        byte[] pdfBytes;
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(pdf, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText("BootFather PDFBox 3.0.8 RAG Extraction Verification Token ALPHA-PDF-505");
                stream.endText();
            }
            pdf.save(baos);
            pdfBytes = baos.toByteArray();
        }

        String pdfText = textExtractor.extract("architecture-spec.pdf", "application/pdf", pdfBytes);
        assertThat(pdfText).contains("BootFather PDFBox 3.0.8").contains("ALPHA-PDF-505");
        assertThat(textExtractor.detectSourceType("architecture-spec.pdf", "application/pdf")).isEqualTo("PDF");

        byte[] mdWithBom = ("\uFEFF# BootFather RAG\r\n\r\n权限感知向量检索测试。\r\n")
                .getBytes(StandardCharsets.UTF_8);
        String mdText = textExtractor.extract("guide.md", "text/markdown", mdWithBom);
        assertThat(mdText).isEqualTo("# BootFather RAG\n\n权限感知向量检索测试。");
        assertThat(textExtractor.detectSourceType("guide.md", "text/markdown")).isEqualTo("MARKDOWN");

        assertThatThrownBy(() -> textExtractor.extract("malware.exe", "application/octet-stream", new byte[]{1, 2, 3, 4}))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("DeterministicHashEmbeddingProvider produces normalized 256-dim vectors with strong ZH/EN similarity separation")
    void deterministicHashEmbeddingProducesNormalizedDiscriminativeVectors() {
        assertThat(embeddingProvider.dimensions()).isEqualTo(256);
        assertThat(embeddingProvider.providerCode()).isEqualTo("deterministic-hash-256");

        float[] engDoc = embeddingProvider.embed("研发架构中心核心规范与密钥标识 ALPHA-ARCH-KEY-901");
        float[] engQuery = embeddingProvider.embed("请查询研发架构规范 ALPHA-ARCH-KEY-901");
        float[] finDoc = embeddingProvider.embed("财务合规中心薪酬保密制度 FIN-SALARY-SECRET-882");
        float[] repeatEngDoc = embeddingProvider.embed("研发架构中心核心规范与密钥标识 ALPHA-ARCH-KEY-901");
        float[] emptyVec = embeddingProvider.embed("   ");

        assertThat(engDoc).hasSize(256);
        assertThat(engDoc).containsExactly(repeatEngDoc);
        assertThat(l2Norm(engDoc)).isCloseTo(1.0, within(1e-4));
        assertThat(l2Norm(emptyVec)).isCloseTo(1.0, within(1e-4));

        double relevantSim = VectorMathUtils.cosineSimilarity(engQuery, engDoc);
        double irrelevantSim = VectorMathUtils.cosineSimilarity(engQuery, finDoc);
        assertThat(relevantSim).isGreaterThan(0.45);
        assertThat(relevantSim).isGreaterThan(irrelevantSim + 0.30);

        String literal = VectorMathUtils.toVectorLiteral(engDoc);
        float[] parsed = VectorMathUtils.parseVectorLiteral(literal);
        assertThat(parsed).hasSize(256);
        assertThat(VectorMathUtils.cosineSimilarity(engDoc, parsed)).isCloseTo(1.0, within(1e-5));
    }

    @Test
    @DisplayName("RagAccessEvaluator enforces full RBAC matrix across PUBLIC/DEPARTMENT/ROLE_RESTRICTED/PRIVATE/SUPER_ADMIN/Tenant")
    void ragAccessEvaluatorEnforcesFullAuthorizationMatrix() {
        AuthSubject superAdmin = new AuthSubject(
                400L, "admin", "Super Admin", 0L, 100L, Set.of(100L, 101L, 102L),
                List.of("SUPER_ADMIN"), List.of("ai:rag:read"), DataScopeLevel.ALL, "WEB");
        AuthSubject engLead = new AuthSubject(
                401L, "eng_lead", "Eng Lead", 0L, 101L, Set.of(101L, 1011L),
                List.of("DEPT_MANAGER"), List.of("ai:rag:read"), DataScopeLevel.DEPT_AND_CHILDREN, "WEB");
        AuthSubject finStaff = new AuthSubject(
                402L, "fin_staff", "Fin Staff", 0L, 102L, Set.of(102L),
                List.of("STAFF_MEMBER"), List.of("ai:rag:read"), DataScopeLevel.SELF_ONLY, "WEB");
        AuthSubject acmeAdmin = new AuthSubject(
                900L, "acme_admin", "ACME Admin", 1001L, 910L, Set.of(910L),
                List.of("SUPER_ADMIN"), List.of("ai:rag:read"), DataScopeLevel.ALL, "WEB");

        // PUBLIC: everyone in same tenant allowed, cross-tenant denied
        assertThat(accessEvaluator.canAccess(engLead, 0L, 100L, RagVisibilityScope.PUBLIC, "", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(finStaff, 0L, 100L, RagVisibilityScope.PUBLIC, "", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(acmeAdmin, 0L, 100L, RagVisibilityScope.PUBLIC, "", 400L)).isFalse();

        // DEPARTMENT: dept 101 & sub-dept 1011 allowed for engLead, dept 102 denied; opposite for finStaff
        assertThat(accessEvaluator.canAccess(engLead, 0L, 101L, RagVisibilityScope.DEPARTMENT, "", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(engLead, 0L, 1011L, RagVisibilityScope.DEPARTMENT, "", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(engLead, 0L, 102L, RagVisibilityScope.DEPARTMENT, "", 400L)).isFalse();
        assertThat(accessEvaluator.canAccess(engLead, 0L, null, RagVisibilityScope.DEPARTMENT, "", 400L)).isFalse();
        assertThat(accessEvaluator.canAccess(engLead, 0L, 0L, RagVisibilityScope.DEPARTMENT, "", 400L)).isFalse();
        AuthSubject unassignedUser = new AuthSubject(
                409L, "unassigned", "Unassigned", 0L, 0L, Set.of(0L),
                List.of("STAFF_MEMBER"), List.of("ai:rag:read"), DataScopeLevel.SELF_ONLY, "WEB");
        assertThat(accessEvaluator.canAccess(unassignedUser, 0L, 0L, RagVisibilityScope.DEPARTMENT, "", 400L)).isFalse();
        assertThat(accessEvaluator.canAccess(finStaff, 0L, 102L, RagVisibilityScope.DEPARTMENT, "", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(finStaff, 0L, 101L, RagVisibilityScope.DEPARTMENT, "", 400L)).isFalse();

        // ROLE_RESTRICTED: only matching role allowed
        assertThat(accessEvaluator.canAccess(
                engLead, 0L, 100L, RagVisibilityScope.ROLE_RESTRICTED, "DEPT_MANAGER,AUDITOR", 400L)).isTrue();
        assertThat(accessEvaluator.canAccess(
                finStaff, 0L, 100L, RagVisibilityScope.ROLE_RESTRICTED, "DEPT_MANAGER,AUDITOR", 400L)).isFalse();
        assertThat(accessEvaluator.canAccess(
                engLead, 0L, 100L, RagVisibilityScope.ROLE_RESTRICTED, "", 400L)).isFalse();

        // PRIVATE: only owner or same-tenant SUPER_ADMIN
        assertThat(accessEvaluator.canAccess(finStaff, 0L, 102L, RagVisibilityScope.PRIVATE, "", 402L)).isTrue();
        assertThat(accessEvaluator.canAccess(engLead, 0L, 102L, RagVisibilityScope.PRIVATE, "", 402L)).isFalse();
        assertThat(accessEvaluator.canAccess(superAdmin, 0L, 102L, RagVisibilityScope.PRIVATE, "", 402L)).isTrue();

        // Cross-tenant isolation: platform admin denied on tenant 1001 unless explicitly scoped to 1001
        assertThat(accessEvaluator.canAccess(superAdmin, 1001L, 910L, RagVisibilityScope.PUBLIC, "", 900L)).isFalse();
        boolean platformScopedAllowed = TenantContext.executeAsTenant(1001L, () ->
                accessEvaluator.canAccess(superAdmin, 1001L, 910L, RagVisibilityScope.PRIVATE, "", 900L));
        assertThat(platformScopedAllowed).isTrue();

        // Non-platform tenant SUPER_ADMIN can NEVER inspect another tenant even if TenantContext changes
        boolean acmeCrossTenant = TenantContext.executeAsTenant(0L, () ->
                accessEvaluator.canAccess(acmeAdmin, 0L, 100L, RagVisibilityScope.PUBLIC, "", 400L));
        assertThat(acmeCrossTenant).isFalse();
    }

    @Test
    @DisplayName("DocumentTextExtractor parses real Apache POI .docx, .xlsx, .pptx and strips HTML cleanly")
    void documentTextExtractorParsesOfficeDocxXlsxPptxAndHtml() throws Exception {
        // 1. Real .docx (paragraph + table)
        byte[] docxBytes;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("BootFather Word 架构设计规范 DOCX-TOKEN-701");
            var tbl = doc.createTable(1, 2);
            tbl.getRow(0).getCell(0).setText("模块");
            tbl.getRow(0).getCell(1).setText("bootfather-core-ai");
            doc.write(out);
            docxBytes = out.toByteArray();
        }
        String docxText = textExtractor.extract("spec.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes);
        assertThat(docxText).contains("DOCX-TOKEN-701").contains("bootfather-core-ai");
        assertThat(textExtractor.detectSourceType("spec.docx", "")).isEqualTo("DOCX");

        // 2. Real .xlsx
        byte[] xlsxBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Pricing");
            var r0 = sheet.createRow(0);
            r0.createCell(0).setCellValue("Provider");
            r0.createCell(1).setCellValue("InputPrice");
            var r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("DeepSeek");
            r1.createCell(1).setCellValue(2.0);
            wb.write(out);
            xlsxBytes = out.toByteArray();
        }
        String xlsxText = textExtractor.extract("pricing.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsxBytes);
        assertThat(xlsxText).contains("# Sheet: Pricing").contains("DeepSeek | 2");
        assertThat(textExtractor.detectSourceType("pricing.xlsx", "")).isEqualTo("XLSX");

        // 3. Real .pptx
        byte[] pptxBytes;
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide();
            XSLFTextBox box = slide.createTextBox();
            box.setText("BootFather v1.1.0 路演方案 PPTX-TOKEN-909");
            ppt.write(out);
            pptxBytes = out.toByteArray();
        }
        String pptxText = textExtractor.extract("deck.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation", pptxBytes);
        assertThat(pptxText).contains("# Slide 1").contains("PPTX-TOKEN-909");
        assertThat(textExtractor.detectSourceType("deck.pptx", "")).isEqualTo("PPTX");

        // 4. HTML stripping scripts & styles + linear-time anti-ReDoS guard on 50,000 unclosed <script> tags
        String html = "<html><head><style>body{color:red}</style><script>alert(1)</script></head>"
                + "<body><h1>BootFather &amp; AI</h1><p>安全合规知识库</p></body></html>";
        String htmlText = textExtractor.extract("guide.html", "text/html", html.getBytes(StandardCharsets.UTF_8));
        assertThat(htmlText).contains("BootFather & AI").contains("安全合规知识库").doesNotContain("alert(1)");
        assertThat(textExtractor.detectSourceType("guide.html", "text/html")).isEqualTo("HTML");

        String redosHtml = "<p>SafeTitle</p>" + "<script>".repeat(50_000);
        long startNanos = System.nanoTime();
        String redosExtracted = textExtractor.extract(
                "redos.html", "text/html", redosHtml.getBytes(StandardCharsets.UTF_8));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertThat(redosExtracted).isEqualTo("SafeTitle");
        assertThat(elapsedMs).isLessThan(1_000L);

        // 5. Length-expanding Unicode uppercase (Turkish 'İ' \u0130 -> "i\u0307") MUST NOT desync indices or crash
        String turkishHtml = "<p>İstanbul</p><style>body{color:red}</style><p>End</p>";
        String turkishExtracted = textExtractor.extract(
                "turkish.html", "text/html", turkishHtml.getBytes(StandardCharsets.UTF_8));
        assertThat(turkishExtracted).contains("İstanbul").contains("End").doesNotContain("color:red");

        String manyDottedI = "\u0130".repeat(25) + "<script>alert(1)</script>TailOK";
        String dottedExtracted = textExtractor.extract(
                "dotted.html", "text/html", manyDottedI.getBytes(StandardCharsets.UTF_8));
        assertThat(dottedExtracted).contains("\u0130".repeat(25)).contains("TailOK").doesNotContain("alert(1)");
    }

    @Test
    @DisplayName("HybridRrfLexicalReranker boosts exact lexical matches over pure vector noise via RRF")
    void hybridRrfRerankerPromotesExactLexicalMatch() {
        HybridRrfLexicalReranker reranker = new HybridRrfLexicalReranker();
        RagSearchHit vagueHit = new RagSearchHit(
                1L, 7001L, 10L, "通用说明", 0, "企业系统一般部署流程说明文档", 0.55, 100L, "PUBLIC");
        RagSearchHit exactHit = new RagSearchHit(
                2L, 7001L, 11L, "错误码手册", 0, "错误码 AI0301 表示 ChatBI SQL AST 拦截了非只读查询语句", 0.54, 100L, "PUBLIC");

        List<RagSearchHit> ranked = reranker.rerank("AI0301 ChatBI SQL AST", List.of(vagueHit, exactHit), 2);
        assertThat(reranker.rerankerCode()).isEqualTo("hybrid-rrf-lexical");
        assertThat(ranked).hasSize(2);
        assertThat(ranked.get(0).chunkId()).isEqualTo(2L);
    }

    private double l2Norm(float[] vec) {
        double sum = 0.0;
        for (float v : vec) {
            sum += (double) v * v;
        }
        return Math.sqrt(sum);
    }
}
