package dev.kamil.fabric.claude.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.kamil.fabric.claude.usage.CodeBlocks.CodeBlock;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CodeBlocksTest {

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String user(String text) {
        return "{\"type\":\"user\",\"message\":{\"content\":\"" + esc(text) + "\"}}";
    }

    private static String toolResult() {
        return "{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"tool_result\",\"content\":\"ok\"}]}}";
    }

    private static String assistant(String text) {
        return "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"" + esc(text) + "\"}]}}";
    }

    private static String flagged(String flag, String text) {
        return "{\"type\":\"assistant\",\"" + flag + "\":true,\"message\":{\"content\":[{\"type\":\"text\",\"text\":\""
                + esc(text) + "\"}]}}";
    }

    private static String block(String lang, String code) {
        return "```" + lang + "\n" + code + "\n```";
    }

    @Test
    void twoBlocksComeNewestFirst() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("go"), assistant(block("bash", "one") + "\ntext\n" + block("bash", "two"))));
        assertEquals(List.of("two", "one"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void blockBeforeLastPromptIsDropped() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "old")), user("b"), assistant(block("sh", "new"))));
        assertEquals(List.of("new"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void toolResultIsNotAPrompt() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "first")), toolResult(),
                assistant(block("sh", "second"))));
        assertEquals(List.of("second", "first"), blocks.stream().map(CodeBlock::code).toList());
    }

    private static final String NOTIFICATION = "<task-notification>\n<task-id>x</task-id>\n</task-notification>";

    @Test
    void taskNotificationStringIsNotAPrompt() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "first")), user(NOTIFICATION),
                assistant(block("sh", "second"))));
        assertEquals(List.of("second", "first"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void taskNotificationArrayIsNotAPrompt() {
        var entry = "{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"" + esc(NOTIFICATION)
                + "\"}]}}";
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "first")), entry,
                assistant(block("sh", "second"))));
        assertEquals(List.of("second", "first"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void loneSystemReminderIsNotAPrompt() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "first")),
                user("<system-reminder>\nnote\n</system-reminder>\n"), assistant(block("sh", "second"))));
        assertEquals(List.of("second", "first"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void promptMentioningTagInTheMiddleIsAPrompt() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "old")),
                user("please explain <task-notification> entries"), assistant(block("sh", "new"))));
        assertEquals(List.of("new"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void runnableLanguages() {
        assertFalse(new CodeBlock("java", "x").runnable());
        assertTrue(new CodeBlock("bash", "x").runnable());
        assertTrue(new CodeBlock("", "x").runnable());
        assertTrue(CodeBlocks.parse("```\nls\n```").get(0).runnable());
    }

    @Test
    void tildeIndentedAndUnclosedFences() {
        var tilde = CodeBlocks.parse("~~~Bash extra\necho hi\n~~~");
        assertEquals(new CodeBlock("bash", "echo hi"), tilde.get(0));
        var indented = CodeBlocks.parse("- item\n   ```sh\n   ls\n     -la\n   ```\n");
        assertEquals(new CodeBlock("sh", "ls\n  -la"), indented.get(0));
        assertTrue(CodeBlocks.parse("```bash\nls\n").isEmpty());
    }

    @Test
    void sidechainAndMetaAreSkipped() {
        var blocks = CodeBlocks.lastAnswer(List.of(user("a"), assistant(block("sh", "keep")),
                flagged("isSidechain", block("sh", "side")), flagged("isMeta", block("sh", "meta"))));
        assertEquals(List.of("keep"), blocks.stream().map(CodeBlock::code).toList());
    }

    @Test
    void tailReadStillFindsLastAnswerAndMissingFileIsEmpty(@TempDir Path dir) throws IOException {
        var lines = new ArrayList<String>();
        lines.add(user("old"));
        lines.add(assistant(block("sh", "x".repeat(3000))));
        lines.add(user("new"));
        lines.add(assistant(block("sh", "tail")));
        var file = dir.resolve("t.jsonl");
        Files.write(file, lines);
        var blocks = CodeBlocks.lastAnswer(file, 600);
        assertEquals(List.of("tail"), blocks.stream().map(CodeBlock::code).toList());
        assertEquals(1, CodeBlocks.lastAnswer(file).size());
        assertTrue(CodeBlocks.lastAnswer(dir.resolve("missing.jsonl")).isEmpty());
    }
}
