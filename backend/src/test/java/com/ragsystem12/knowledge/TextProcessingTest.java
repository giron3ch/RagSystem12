package com.ragsystem12.knowledge;

import com.ragsystem12.common.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextProcessingTest {
    @TempDir
    Path directory;

    private final DocumentTextParser parser = new DocumentTextParser();
    private final TextChunker chunker = new TextChunker();

    @Test
    void normalizesUtf8TextWithoutRemovingParagraphOrTableContent() throws IOException {
        Path file = directory.resolve("rules.txt");
        Files.writeString(file, "\uFEFF# 借阅规则\r\n\r\n本科生可借 10 册。  \r\n\r\n| 用户 | 借期 |\r\n| 本科生 | 30 天 |\r\n", StandardCharsets.UTF_8);

        assertThat(parser.parse(file, "rules.txt"))
                .isEqualTo("# 借阅规则\n\n本科生可借 10 册。\n\n| 用户 | 借期 |\n| 本科生 | 30 天 |");
    }

    @Test
    void rejectsBinaryDisguisedAsTextAndInvalidPdf() throws IOException {
        Path text = directory.resolve("binary.txt");
        Files.write(text, new byte[]{0, 1, 2, 3});
        Path invalidPdf = directory.resolve("fake.pdf");
        Files.writeString(invalidPdf, "plain text pretending to be a PDF", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(text, "binary.txt"))
                .isInstanceOf(ApiException.class).hasMessageContaining("有效文本");
        assertThatThrownBy(() -> parser.parse(invalidPdf, "fake.pdf"))
                .isInstanceOf(ApiException.class).hasMessageContaining("格式不匹配");
        assertThatThrownBy(() -> parser.extension("rules.md"))
                .isInstanceOf(ApiException.class).hasMessageContaining("支持 PDF、DOCX、TXT 文件");
    }

    @Test
    void extractsTextFromAnActualPdf() throws IOException {
        Path file = directory.resolve("guide.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText("RagSystem12 library guide: borrow 10 books for 30 days.");
                stream.endText();
            }
            document.save(file.toFile());
        }

        assertThat(parser.parse(file, "guide.pdf")).contains("borrow 10 books for 30 days");
    }

    @Test
    void extractsDocxParagraphsAndTableCells() throws IOException {
        Path file = directory.resolve("guide.docx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            entry(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                    </Types>
                    """);
            entry(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                    </Relationships>
                    """);
            entry(zip, "word/document.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                      <w:p><w:r><w:t>图书馆借阅规定</w:t></w:r></w:p>
                      <w:p><w:r><w:t>本科生可借阅十册图书。</w:t></w:r></w:p>
                      <w:tbl><w:tr><w:tc><w:p><w:r><w:t>借期</w:t></w:r></w:p></w:tc>
                      <w:tc><w:p><w:r><w:t>三十天</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                    </w:body></w:document>
                    """);
        }

        assertThat(parser.parse(file, "guide.docx"))
                .contains("图书馆借阅规定", "本科生可借阅十册图书", "借期", "三十天");
    }

    @Test
    void headingBoundariesPreserveSourceParagraphNumbers() {
        var chunks = chunker.split("# 借阅\n借阅期限为 30 天。\n# 续借\n到期前可续借一次。", 650, 80);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.getFirst().heading()).isEqualTo("借阅");
        assertThat(chunks.getFirst().positionLabel()).isEqualTo("第 1–2 段");
        assertThat(chunks.get(1).heading()).isEqualTo("续借");
        assertThat(chunks.get(1).positionLabel()).isEqualTo("第 3–4 段");
        assertThat(chunks.get(1).content()).contains("到期前可续借一次");
    }

    @Test
    void splitsLongParagraphWithRealOverlappingTextAndNoMissingTail() {
        String text = "";
        for (int index = 0; index < 100; index++) {
            text += "第" + index + "条规则规定借阅图书需要保管完好。";
        }
        var chunks = chunker.split(text, 200, 40);

        assertThat(chunks.size()).isGreaterThan(3);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.content()).isNotBlank().hasSizeLessThanOrEqualTo(260);
            assertThat(chunk.positionLabel()).isEqualTo("第 1–1 段");
        });
        String first = chunks.getFirst().content();
        assertThat(chunks.get(1).content()).startsWith(first.substring(first.length() - 40));
        assertThat(chunks.getLast().content()).endsWith("第99条规则规定借阅图书需要保管完好。");
    }

    private void entry(ZipOutputStream zip, String name, String value) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
