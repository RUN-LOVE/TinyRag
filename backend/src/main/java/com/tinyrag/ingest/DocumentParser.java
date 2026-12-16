package com.tinyrag.ingest;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.tika.Tika;
import org.apache.tika.exception.TikaException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DocumentParser {
    private static final int CHUNK_SIZE = 800;
    private static final int CHUNK_OVERLAP = 100;
    private static final Pattern HEADING = Pattern.compile("^ {0,3}#{1,6}(?:[ \\t]+(.*))?$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");

    record SourceChunk(String content, String location) {
    }

    static List<SourceChunk> parse(Path file, String kind) throws IOException, TikaException {
        List<SourceChunk> chunks = new ArrayList<>();
        switch (kind) {
            case "PDF" -> parsePdf(file, chunks);
            case "MD" -> parseMarkdown(file, chunks);
            case "TXT" -> {
                Tika tika = new Tika();
                // TXT 已在上传时校验 UTF-8 和 10 MB 上限，避免 Tika 默认只返回前 10 万字符。
                tika.setMaxStringLength(10 * 1024 * 1024);
                split(tika.parseToString(file), null, chunks);
            }
            default -> throw new IllegalArgumentException("不支持的文档类型");
        }
        return chunks;
    }

    private static void parsePdf(Path file, List<SourceChunk> chunks) throws IOException {
        try (PDDocument pdf = PDDocument.load(file.toFile())) {
            // 单次遍历，在每页结束时切片。空白页没有分块，但后续页码保持原样。
            StringWriter pageText = new StringWriter();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void endPage(PDPage page) throws IOException {
                    super.endPage(page);
                    split(pageText.toString(), "第 " + getCurrentPageNo() + " 页", chunks);
                    pageText.getBuffer().setLength(0);
                }
            };
            stripper.writeText(pdf, pageText);
        }
    }

    private static void parseMarkdown(Path file, List<SourceChunk> chunks) throws IOException {
        StringBuilder section = new StringBuilder();
        String title = null;
        String fence = null;
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.replace("\uFEFF", "").replace('\u0000', ' ');
                // 代码示例中的 # 注释不能切换 Markdown 章节。
                Matcher delimiter = FENCE.matcher(line);
                if (delimiter.matches()) {
                    String marker = delimiter.group(1);
                    if (fence == null) {
                        fence = marker;
                    } else if (marker.startsWith(fence) && delimiter.group(2).isBlank()) {
                        fence = null;
                    }
                } else if (fence == null) {
                    Matcher heading = HEADING.matcher(line);
                    if (heading.matches()) {
                        split(section.toString(), title, chunks);
                        section.setLength(0);
                        title = headingText(heading.group(1));
                    }
                }
                section.append(line).append('\n');
            }
        }
        split(section.toString(), title, chunks);
    }

    private static String headingText(String raw) {
        if (raw == null) {
            return null;
        }
        String title = raw.strip().replaceFirst("(?:^|[ \\t])#+$", "").stripTrailing();
        if (title.isBlank()) {
            return null;
        }
        // 标题会重复写入每个分块和引用快照，超长标题只截取展示部分。
        return title.codePointCount(0, title.length()) <= 120
                ? title : title.substring(0, title.offsetByCodePoints(0, 120)) + "…";
    }

    private static void split(String source, String location, List<SourceChunk> chunks) {
        String text = source.replace('\u0000', ' ').strip()
                .replaceAll("[\\t\\r ]+", " ").replaceAll("\\n{3,}", "\n\n");
        // 只在同一页或章节内重叠，按 Unicode 码点切分以保留完整字符。
        int remaining = text.codePointCount(0, text.length());
        int start = 0;
        while (remaining > 0) {
            int length = Math.min(remaining, CHUNK_SIZE);
            int end = text.offsetByCodePoints(start, length);
            String chunk = text.substring(start, end).strip();
            if (!chunk.isEmpty()) {
                chunks.add(new SourceChunk(chunk, location));
            }
            if (length == remaining) {
                break;
            }
            start = text.offsetByCodePoints(end, -CHUNK_OVERLAP);
            remaining -= length - CHUNK_OVERLAP;
        }
    }
}
