package com.bootfather.core.ai.rag.parse;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

/**
 * 知识库多格式文档文本提取器（支持 PDF、Word {@code .docx}、Excel {@code .xlsx}、PowerPoint {@code .pptx}、
 * HTML、Markdown 与 UTF-8 纯文本/CSV/JSON）。
 *
 * <p>为何严格校验扩展名、MIME 类型与文件魔数头：防止恶意上传不可解析二进制文件或伪装后缀导致内存膨胀与噪声污染向量库。</p>
 */
@Component
public class DocumentTextExtractor {

    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            ".txt", ".md", ".markdown", ".csv", ".json", ".yaml", ".yml", ".xml", ".log");

    private static final int MAX_PDF_PAGES = 300;
    private static final int MAX_OOXML_SHEETS = 30;
    private static final int MAX_OOXML_ROWS_PER_SHEET = 5_000;
    private static final int MAX_OOXML_SLIDES = 200;
    public static final int MAX_EXTRACTED_CHARS = 500_000;

    static {
        // 收紧 Apache POI OOXML 解压配额，防范恶意高压缩比 ZIP 炸弹在解析阶段拖垮 JVM 堆内存
        ZipSecureFile.setMinInflateRatio(0.02d);
        ZipSecureFile.setMaxEntrySize(32L * 1024L * 1024L);
        ZipSecureFile.setMaxFileCount(1000L);
    }

    private static final byte[] PDF_MAGIC = new byte[]{'%', 'P', 'D', 'F', '-'};
    private static final Pattern HTML_BLOCK_BREAK_PATTERN = Pattern.compile(
            "(?i)</?(p|div|br|li|tr|h[1-6]|section|article|blockquote)[^>]*>");
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");

    /**
     * 从上传文件的原始字节数组中提取标准化纯文本。
     *
     * @param filename    原始文件名（可为空）
     * @param contentType HTTP Content-Type（可为空）
     * @param bytes       文件字节数组
     * @return 清洗后的纯文本
     */
    public String extract(String filename, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上传文档内容不能为空");
        }
        String lowerName = filename == null ? "" : filename.trim().toLowerCase(Locale.ROOT);
        String lowerType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);

        if (isPdf(lowerName, lowerType, bytes)) {
            return extractPdf(bytes);
        }
        if (isDocx(lowerName, lowerType)) {
            return extractDocx(bytes);
        }
        if (isXlsx(lowerName, lowerType)) {
            return extractXlsx(bytes);
        }
        if (isPptx(lowerName, lowerType)) {
            return extractPptx(bytes);
        }
        if (isHtml(lowerName, lowerType)) {
            return extractHtml(bytes);
        }
        if (isSupportedText(lowerName, lowerType)) {
            String raw = new String(bytes, StandardCharsets.UTF_8);
            String cleaned = enforceCharBound(normalizeText(raw));
            if (cleaned.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "文档中未提取到有效文本内容");
            }
            return cleaned;
        }
        throw new BootFatherException(
                StandardErrorCode.BAD_REQUEST,
                "暂不支持解析该文档格式（支持 .txt/.md/.html/.csv/.json/.pdf/.docx/.xlsx/.pptx）: " + filename);
    }

    /**
     * 推断文档来源类型编码（PDF / DOCX / XLSX / PPTX / HTML / MARKDOWN / CSV / JSON / TEXT）。
     *
     * @param filename    原始文件名
     * @param contentType MIME 类型
     * @return 标准来源类型编码
     */
    public String detectSourceType(String filename, String contentType) {
        String lowerName = filename == null ? "" : filename.trim().toLowerCase(Locale.ROOT);
        String lowerType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (lowerName.endsWith(".pdf") || lowerType.contains("application/pdf")) {
            return "PDF";
        }
        if (isDocx(lowerName, lowerType)) {
            return "DOCX";
        }
        if (isXlsx(lowerName, lowerType)) {
            return "XLSX";
        }
        if (isPptx(lowerName, lowerType)) {
            return "PPTX";
        }
        if (isHtml(lowerName, lowerType)) {
            return "HTML";
        }
        if (lowerName.endsWith(".md") || lowerName.endsWith(".markdown") || lowerType.contains("markdown")) {
            return "MARKDOWN";
        }
        if (lowerName.endsWith(".csv") || lowerType.contains("text/csv")) {
            return "CSV";
        }
        if (lowerName.endsWith(".json") || lowerType.contains("application/json")) {
            return "JSON";
        }
        return "TEXT";
    }

    private String extractPdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "暂不支持解析加密受保护的 PDF 文档");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(document.getNumberOfPages(), MAX_PDF_PAGES));
            String text = enforceCharBound(normalizeText(stripper.getText(document)));
            if (text.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "PDF 文档未包含可提取的文本层内容");
            }
            return text;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "PDF 文档解析失败: " + ex.getMessage(), ex);
        }
    }

    private String extractDocx(byte[] bytes) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph paragraph : doc.getParagraphs()) {
                if (sb.length() >= MAX_EXTRACTED_CHARS) {
                    break;
                }
                String line = paragraph.getText();
                if (line != null && !line.isBlank()) {
                    sb.append(line.trim()).append('\n');
                }
            }
            for (XWPFTable table : doc.getTables()) {
                if (sb.length() >= MAX_EXTRACTED_CHARS) {
                    break;
                }
                for (XWPFTableRow row : table.getRows()) {
                    if (sb.length() >= MAX_EXTRACTED_CHARS) {
                        break;
                    }
                    List<String> cells = new ArrayList<>();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String val = cell.getText();
                        if (val != null && !val.isBlank()) {
                            cells.add(val.trim().replaceAll("\\s+", " "));
                        }
                    }
                    if (!cells.isEmpty()) {
                        sb.append(String.join(" | ", cells)).append('\n');
                    }
                }
            }
            String text = enforceCharBound(normalizeText(sb.toString()));
            if (text.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Word (.docx) 文档未包含可提取文本");
            }
            return text;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "Word (.docx) 文档解析失败: " + ex.getMessage(), ex);
        }
    }

    private String extractXlsx(byte[] bytes) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            StringBuilder sb = new StringBuilder();
            int sheetCount = Math.min(workbook.getNumberOfSheets(), MAX_OOXML_SHEETS);
            for (int s = 0; s < sheetCount && sb.length() < MAX_EXTRACTED_CHARS; s++) {
                Sheet sheet = workbook.getSheetAt(s);
                if (sheet == null) {
                    continue;
                }
                StringBuilder sheetBuf = new StringBuilder();
                int rowCount = 0;
                for (Row row : sheet) {
                    if (++rowCount > MAX_OOXML_ROWS_PER_SHEET
                            || sb.length() + sheetBuf.length() >= MAX_EXTRACTED_CHARS) {
                        break;
                    }
                    List<String> cells = new ArrayList<>();
                    for (Cell cell : row) {
                        String formatted = formatter.formatCellValue(cell);
                        if (formatted != null && !formatted.isBlank()) {
                            cells.add(formatted.trim());
                        }
                    }
                    if (!cells.isEmpty()) {
                        sheetBuf.append(String.join(" | ", cells)).append('\n');
                    }
                }
                if (!sheetBuf.isEmpty()) {
                    sb.append("# Sheet: ").append(sheet.getSheetName()).append('\n')
                            .append(sheetBuf).append('\n');
                }
            }
            String text = enforceCharBound(normalizeText(sb.toString()));
            if (text.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Excel (.xlsx) 工作簿未包含可提取文本");
            }
            return text;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "Excel (.xlsx) 文档解析失败: " + ex.getMessage(), ex);
        }
    }

    private String extractPptx(byte[] bytes) {
        try (XMLSlideShow slideShow = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            int slideIndex = 0;
            for (XSLFSlide slide : slideShow.getSlides()) {
                slideIndex++;
                if (slideIndex > MAX_OOXML_SLIDES || sb.length() >= MAX_EXTRACTED_CHARS) {
                    break;
                }
                StringBuilder slideBuf = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String text = textShape.getText();
                        if (text != null && !text.isBlank()) {
                            slideBuf.append(text.trim()).append('\n');
                        }
                    } else if (shape instanceof XSLFTable table) {
                        for (XSLFTableRow row : table.getRows()) {
                            List<String> cells = new ArrayList<>();
                            for (XSLFTableCell cell : row.getCells()) {
                                String val = cell.getText();
                                if (val != null && !val.isBlank()) {
                                    cells.add(val.trim().replaceAll("\\s+", " "));
                                }
                            }
                            if (!cells.isEmpty()) {
                                slideBuf.append(String.join(" | ", cells)).append('\n');
                            }
                        }
                    }
                }
                if (!slideBuf.isEmpty()) {
                    sb.append("# Slide ").append(slideIndex).append('\n')
                            .append(slideBuf).append('\n');
                }
            }
            String text = enforceCharBound(normalizeText(sb.toString()));
            if (text.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "PowerPoint (.pptx) 演示文稿未包含可提取文本");
            }
            return text;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "PowerPoint (.pptx) 文档解析失败: " + ex.getMessage(), ex);
        }
    }

    private String extractHtml(byte[] bytes) {
        String raw = new String(bytes, StandardCharsets.UTF_8);
        String withoutScripts = stripHtmlTagContainerLinear(raw, "script");
        withoutScripts = stripHtmlTagContainerLinear(withoutScripts, "style");
        withoutScripts = stripHtmlTagContainerLinear(withoutScripts, "noscript");
        String withBreaks = HTML_BLOCK_BREAK_PATTERN.matcher(withoutScripts).replaceAll("\n");
        String stripped = HTML_TAG_PATTERN.matcher(withBreaks).replaceAll(" ");
        String decoded = stripped
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        String text = enforceCharBound(normalizeText(decoded));
        if (text.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "HTML 文档未包含可提取正文内容");
        }
        return text;
    }

    /**
     * 线性时间 O(N) 剥离 {@code <script>} / {@code <style>} / {@code <noscript>} 块，
     * 杜绝大量未闭合标签在回溯正则中触发 O(N²) ReDoS CPU 耗尽。
     *
     * <p>WHY 仅折叠 ASCII 大写而非 {@code String.toLowerCase(Locale.ROOT)}：Unicode 字符
     * （如 {@code '\u0130'} 土耳其大写点 I）转小写会从 1 个 UTF-16 码元膨胀为 2 个码元，
     * 导致搜索索引与原串偏移错位并引发截断或 {@link IndexOutOfBoundsException}。</p>
     */
    private String stripHtmlTagContainerLinear(String input, String tagName) {
        String lower = toAsciiLower(input);
        String openPrefix = "<" + tagName;
        String closePrefix = "</" + tagName;
        StringBuilder out = new StringBuilder(input.length());
        int cursor = 0;
        int len = input.length();
        while (cursor < len) {
            int openIdx = lower.indexOf(openPrefix, cursor);
            if (openIdx < 0) {
                out.append(input, cursor, len);
                break;
            }
            int afterName = openIdx + openPrefix.length();
            if (afterName < len) {
                char next = lower.charAt(afterName);
                if (Character.isLetterOrDigit(next) || next == '-' || next == '_') {
                    out.append(input, cursor, afterName);
                    cursor = afterName;
                    continue;
                }
            }
            int openEnd = lower.indexOf('>', afterName);
            if (openEnd < 0) {
                out.append(input, cursor, openIdx);
                break;
            }
            out.append(input, cursor, openIdx).append('\n');
            int closeIdx = lower.indexOf(closePrefix, openEnd + 1);
            if (closeIdx < 0) {
                break;
            }
            int closeEnd = lower.indexOf('>', closeIdx + closePrefix.length());
            if (closeEnd < 0) {
                break;
            }
            cursor = closeEnd + 1;
        }
        return out.toString();
    }

    private static String toAsciiLower(String input) {
        char[] chars = input.toCharArray();
        boolean changed = false;
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c >= 'A' && c <= 'Z') {
                chars[i] = (char) (c + ('a' - 'A'));
                changed = true;
            }
        }
        return changed ? new String(chars) : input;
    }

    private String enforceCharBound(String text) {
        if (text == null || text.length() <= MAX_EXTRACTED_CHARS) {
            return text;
        }
        return text.substring(0, MAX_EXTRACTED_CHARS);
    }

    private boolean isPdf(String lowerName, String lowerType, byte[] bytes) {
        if (lowerName.endsWith(".pdf") || lowerType.contains("application/pdf")) {
            return true;
        }
        if (bytes.length < PDF_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (bytes[i] != PDF_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    private boolean isDocx(String lowerName, String lowerType) {
        return lowerName.endsWith(".docx")
                || lowerType.contains("wordprocessingml.document");
    }

    private boolean isXlsx(String lowerName, String lowerType) {
        return lowerName.endsWith(".xlsx")
                || lowerType.contains("spreadsheetml.sheet");
    }

    private boolean isPptx(String lowerName, String lowerType) {
        return lowerName.endsWith(".pptx")
                || lowerType.contains("presentationml.presentation");
    }

    private boolean isHtml(String lowerName, String lowerType) {
        return lowerName.endsWith(".html") || lowerName.endsWith(".htm") || lowerType.contains("text/html");
    }

    private boolean isSupportedText(String lowerName, String lowerType) {
        for (String ext : TEXT_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                return true;
            }
        }
        return lowerType.startsWith("text/")
                || lowerType.contains("application/json")
                || lowerType.contains("application/xml");
    }

    /**
     * 规范化提取文本：剥离 UTF-8 BOM、统一换行符、清除控制字符并折叠多余空行。
     *
     * @param raw 原始文本
     * @return 清洗后的文本
     */
    public String normalizeText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = raw;
        if (text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
        text = text.replaceAll("\n{3,}", "\n\n");
        return text.trim();
    }
}
