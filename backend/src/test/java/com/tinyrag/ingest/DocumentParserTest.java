package com.tinyrag.ingest;

import com.tinyrag.ingest.DocumentParser.SourceChunk;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedChunk;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentParserTest {
    @TempDir
    Path directory;

    @Test
    void pdfSkipsBlankPageWithoutRenumberingLaterPages() throws Exception {
        Path file = directory.resolve("pages.pdf");
        try (PDDocument pdf = new PDDocument()) {
            addPage(pdf, "First page");
            pdf.addPage(new PDPage());
            addPage(pdf, "Last page");
            pdf.save(file.toFile());
        }
        assertEquals(List.of(
                new SourceChunk("First page", "第 1 页"),
                new SourceChunk("Last page", "第 3 页")), DocumentParser.parse(file, "PDF"));
    }

    @Test
    void markdownKeepsCodeCommentsWithinTheCorrectSection() throws Exception {
        Path file = directory.resolve("guide.md");
        Files.writeString(file, "前言\n# 配置\n~~~sh\n# 注释\n~~~\n  ## 验证 ##\n测试");
        List<SourceChunk> chunks = DocumentParser.parse(file, "MD");
        assertEquals(3, chunks.size());
        assertNull(chunks.getFirst().location());
        assertEquals("配置", chunks.get(1).location());
        assertTrue(chunks.get(1).content().contains("# 注释"));
        assertEquals("验证", chunks.getLast().location());
    }

    @Test
    void overlapAndLocationSurviveEmbeddingBatches() throws Exception {
        Path file = directory.resolve("long.md");
        Files.writeString(file, "\uFEFF# 任务\n" + "文".repeat(695) + "🔎".repeat(100) + "结束\n## 说明\n下一节");
        var vectorizer = new DocumentVectorizer(new LocalEmbeddingService(), 1, 64);
        List<VectorizedChunk> chunks = vectorizer.vectorizeChunks(DocumentParser.parse(file, "MD")).chunks();
        assertEquals(List.of("任务", "任务", "说明"), chunks.stream().map(VectorizedChunk::location).toList());
        assertTrue(chunks.getFirst().content().endsWith("🔎".repeat(100)));
        assertEquals("🔎".repeat(100) + "结束", chunks.get(1).content());
        assertEquals("## 说明\n下一节", chunks.getLast().content());
    }

    @Test
    void textKeepsTailAndUsesChunkNumberFallback() throws Exception {
        Path file = directory.resolve("long.txt");
        Files.writeString(file, "example ".repeat(13_000) + "last words");
        List<SourceChunk> chunks = DocumentParser.parse(file, "TXT");
        assertNull(chunks.getFirst().location());
        assertTrue(chunks.getLast().content().endsWith("last words"));
    }

    private static void addPage(PDDocument pdf, String content) throws IOException {
        PDPage page = new PDPage();
        pdf.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(pdf, page)) {
            stream.beginText();
            stream.setFont(PDType1Font.HELVETICA, 12);
            stream.newLineAtOffset(72, 700);
            stream.showText(content);
            stream.endText();
        }
    }
}
