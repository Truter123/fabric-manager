package dev.kamil.fabric.claude.usage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Extracts the fenced code blocks of the last answer of a Claude Code transcript. */
public final class CodeBlocks {

    /** How many bytes from the end of a transcript are read. */
    static final long TAIL_BYTES = 4L * 1024 * 1024;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FENCE = Pattern.compile("^( *)(`{3,}|~{3,})(.*)$");
    private static final Set<String> SHELLS = Set.of("", "bash", "sh", "shell", "zsh", "console", "shellsession");

    private CodeBlocks() {
    }

    /** A fenced block: its language (lower-case, may be empty) and its code. */
    public record CodeBlock(String language, String code) {

        /** True when the block is meant for a shell: bash, sh, shell, zsh, console, shellsession or no language. */
        public boolean runnable() {
            return SHELLS.contains(language);
        }
    }

    /** Parses the fenced blocks of a Markdown text, in order of appearance. An unclosed fence is ignored. */
    public static List<CodeBlock> parse(String markdown) {
        var blocks = new ArrayList<CodeBlock>();
        if (markdown == null) {
            return blocks;
        }
        var lines = markdown.split("\r?\n", -1);
        var i = 0;
        while (i < lines.length) {
            var open = FENCE.matcher(lines[i]);
            if (!open.matches() || (open.group(2).charAt(0) == '`' && open.group(3).contains("`"))) {
                i++;
                continue;
            }
            var indent = open.group(1).length();
            var mark = open.group(2);
            var info = open.group(3).strip();
            var body = new ArrayList<String>();
            var closed = false;
            var j = i + 1;
            for (; j < lines.length; j++) {
                var line = lines[j];
                var close = FENCE.matcher(line);
                if (close.matches() && close.group(3).isBlank() && close.group(2).charAt(0) == mark.charAt(0)
                        && close.group(2).length() >= mark.length()) {
                    closed = true;
                    break;
                }
                body.add(stripIndent(line, indent));
            }
            if (!closed) {
                break;
            }
            var code = String.join("\n", body);
            if (!code.isBlank()) {
                var language = info.isEmpty() ? "" : info.split("\\s+")[0].toLowerCase(Locale.ROOT);
                blocks.add(new CodeBlock(language, code));
            }
            i = j + 1;
        }
        return blocks;
    }

    /** The code blocks of the last answer (all assistant text after the last real user prompt), newest first. */
    public static List<CodeBlock> lastAnswer(List<String> jsonlLines) {
        var texts = new ArrayList<String>();
        for (var line : jsonlLines) {
            var root = parseLine(line);
            if (root == null) {
                continue;
            }
            var type = root.path("type").asText("");
            if (!"user".equals(type) && !"assistant".equals(type)) {
                continue;
            }
            if (root.path("isSidechain").asBoolean(false) || root.path("isMeta").asBoolean(false)) {
                continue;
            }
            var content = root.path("message").path("content");
            if ("user".equals(type)) {
                if (!isToolResultOnly(content) && !harnessMessage(userText(content))) {
                    texts.clear();
                }
                continue;
            }
            var body = TranscriptMarkdown.body(content);
            if (!body.isBlank()) {
                texts.add(body);
            }
        }
        var blocks = new ArrayList<CodeBlock>();
        for (var text : texts) {
            blocks.addAll(parse(text));
        }
        Collections.reverse(blocks);
        return blocks;
    }

    /** Like {@link #lastAnswer(List)} but reads only the tail of the file; empty when it is missing or unreadable. */
    public static List<CodeBlock> lastAnswer(Path transcript) {
        return lastAnswer(transcript, TAIL_BYTES);
    }

    static List<CodeBlock> lastAnswer(Path transcript, long tailBytes) {
        try (var file = new RandomAccessFile(transcript.toFile(), "r")) {
            var start = Math.max(0, file.length() - tailBytes);
            var bytes = new byte[(int) (file.length() - start)];
            file.seek(start);
            file.readFully(bytes);
            var lines = new ArrayList<>(Arrays.asList(new String(bytes, StandardCharsets.UTF_8).split("\r?\n")));
            if (start > 0 && !lines.isEmpty()) {
                lines.remove(0);
            }
            return lastAnswer(lines);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private static boolean isToolResultOnly(JsonNode content) {
        if (!content.isArray() || content.isEmpty()) {
            return false;
        }
        for (var item : content) {
            if (!"tool_result".equals(item.path("type").asText(""))) {
                return false;
            }
        }
        return true;
    }

    /**
     * True when a user entry was written by the Claude Code harness, not typed by the user (a finished background
     * agent's {@code <task-notification>}, or a lone {@code <system-reminder>} block). Such an entry is not a
     * prompt, so the blocks collected before it still belong to the last answer. Add new harness prefixes here.
     */
    static boolean harnessMessage(String text) {
        if (text == null) {
            return false;
        }
        var t = text.stripLeading();
        if (t.startsWith("<task-notification>")) {
            return true;
        }
        var stripped = t.strip();
        return stripped.startsWith("<system-reminder>") && stripped.endsWith("</system-reminder>")
                && stripped.indexOf("</system-reminder>") == stripped.length() - "</system-reminder>".length()
                && stripped.indexOf("<system-reminder>", 1) < 0;
    }

    private static String userText(JsonNode content) {
        if (content.isTextual()) {
            return content.asText();
        }
        var sb = new StringBuilder();
        if (content.isArray()) {
            for (var item : content) {
                if ("text".equals(item.path("type").asText(""))) {
                    sb.append(item.path("text").asText(""));
                }
            }
        }
        return sb.toString();
    }

    private static String stripIndent(String line, int indent) {
        var n = 0;
        while (n < indent && n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return line.substring(n);
    }

    private static JsonNode parseLine(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(line);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
