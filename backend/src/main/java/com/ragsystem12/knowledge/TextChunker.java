package com.ragsystem12.knowledge;

import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Paragraph-first segmentation with bounded sentence overlap and source offsets. */
@Component
public class TextChunker {
    private static final Pattern HEADING = Pattern.compile("^(#{1,6}\\s+.+|第[一二三四五六七八九十百0-9]+[章节部分].*|[0-9]+(?:\\.[0-9]+)*[.、\\s]+.{1,70})$");

    public record Piece(int ordinal, String heading, String content, String positionLabel) { }

    public List<Piece> split(String text, int targetSize, int overlap) {
        int size = Math.max(150, Math.min(targetSize, 2000));
        int overlapLength = Math.max(0, Math.min(overlap, size / 4));
        List<Piece> pieces = new ArrayList<>();
        String[] paragraphs = DocumentTextParser.normalize(text).split("\\n\\s*\\n|\\n");
        String heading = "正文";
        StringBuilder buffer = new StringBuilder();
        int firstParagraph = 1;
        int lastParagraph = 1;
        for (int index = 0; index < paragraphs.length; index++) {
            String paragraph = paragraphs[index].strip();
            if (paragraph.isEmpty()) {
                continue;
            }
            boolean isHeading = paragraph.length() <= 100 && HEADING.matcher(paragraph).matches();
            if (isHeading && !buffer.isEmpty()) {
                append(pieces, heading, buffer.toString(), firstParagraph, lastParagraph);
                buffer.setLength(0);
            }
            if (isHeading) {
                heading = paragraph.replaceFirst("^#{1,6}\\s+", "");
            }
            if (!buffer.isEmpty() && buffer.length() + paragraph.length() + 1 > size) {
                append(pieces, heading, buffer.toString(), firstParagraph, lastParagraph);
                String tail = tail(buffer.toString(), overlapLength);
                buffer.setLength(0);
                buffer.append(tail);
                firstParagraph = lastParagraph;
            }
            if (buffer.isEmpty()) {
                firstParagraph = index + 1;
            }
            if (!buffer.isEmpty()) {
                buffer.append('\n');
            }
            buffer.append(paragraph);
            lastParagraph = index + 1;
            while (buffer.length() > size * 1.3) {
                int boundary = sentenceBoundary(buffer, size);
                append(pieces, heading, buffer.substring(0, boundary), firstParagraph, lastParagraph);
                String remainder = tail(buffer.substring(0, boundary), overlapLength) + buffer.substring(boundary);
                buffer.setLength(0);
                buffer.append(remainder.strip());
                firstParagraph = lastParagraph;
            }
        }
        if (!buffer.isEmpty()) {
            append(pieces, heading, buffer.toString(), firstParagraph, lastParagraph);
        }
        return pieces;
    }

    private int sentenceBoundary(CharSequence text, int target) {
        for (int index = target; index >= target / 2; index--) {
            if ("。！？；\n.!?".indexOf(text.charAt(index - 1)) >= 0) {
                return index;
            }
        }
        return target;
    }

    private String tail(String text, int length) {
        if (length == 0) {
            return "";
        }
        int start = Math.max(0, text.length() - length);
        int newline = text.indexOf('\n', start);
        if (newline >= 0 && newline + 1 < text.length()) {
            start = newline + 1;
        }
        return text.substring(start);
    }

    private void append(List<Piece> target, String heading, String text, int first, int last) {
        target.add(new Piece(target.size() + 1, heading, text.strip(), "第 " + first + "–" + last + " 段"));
    }
}
