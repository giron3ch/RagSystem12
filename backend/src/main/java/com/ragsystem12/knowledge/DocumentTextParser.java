package com.ragsystem12.knowledge;

import com.ragsystem12.common.ApiException;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Component;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/** Extracts text without OCR; source location uses stable paragraph numbers. */
@Component
public class DocumentTextParser {
    private static final int MAX_TEXT_LENGTH = 2_000_000;
    private static final Set<String> FORMATS = Set.of("pdf", "docx", "txt");

    public String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!FORMATS.contains(extension)) {
            throw ApiException.badRequest("支持 PDF、DOCX、TXT 文件");
        }
        return extension;
    }

    public String parse(Path path, String filename) {
        String extension = extension(filename);
        try {
            String content;
            if (extension.equals("txt")) {
                content = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(Files.readAllBytes(path))).toString();
                if (content.indexOf('\0') >= 0) {
                    throw ApiException.badRequest("文件内容不是有效文本");
                }
            } else {
                String mime = new Tika().detect(path);
                if (extension.equals("pdf") && !mime.equals("application/pdf")) {
                    throw ApiException.badRequest("文件内容与 PDF 格式不匹配");
                }
                if (extension.equals("docx") && !mime.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) {
                    throw ApiException.badRequest("文件内容与 DOCX 格式不匹配");
                }
                BodyContentHandler handler = new BodyContentHandler(MAX_TEXT_LENGTH);
                try (InputStream stream = Files.newInputStream(path)) {
                    new AutoDetectParser().parse(stream, handler, new Metadata(), new ParseContext());
                }
                content = handler.toString();
            }
            content = normalize(content);
            if (content.isBlank()) {
                throw ApiException.badRequest("未提取到正文，请上传包含可读取文字的文件");
            }
            if (content.length() > MAX_TEXT_LENGTH) {
                throw ApiException.badRequest("文档正文超过 200 万字符，请拆分上传");
            }
            return content;
        } catch (ApiException exception) {
            throw exception;
        } catch (CharacterCodingException exception) {
            throw ApiException.badRequest("文本文件请使用 UTF-8 编码");
        } catch (Exception exception) {
            throw ApiException.badRequest("文档解析失败，请检查文件是否损坏、加密或内容过长");
        }
    }

    public static String normalize(String content) {
        return content.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
    }
}
