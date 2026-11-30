package dev.kamil.fabric.claude.live;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ClassifierTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Classifier.Classified c(String tool, String json) throws Exception {
        return Classifier.classify(tool, JSON.readTree(json));
    }

    private static Stations bash(String command) throws Exception {
        return c("Bash", JSON.createObjectNode().put("command", command).toString()).station();
    }

    @Test
    void memoryPathIsMemory() throws Exception {
        assertEquals(Stations.MEMORY,
                c("Read", "{\"file_path\":\"/home/k/.claude/projects/x/memory/a.md\"}").station());
    }

    @Test
    void readIsFilesWithLastTwoLabel() throws Exception {
        var r = c("Read", "{\"file_path\":\"src/A.java\"}");
        assertEquals(Stations.FILES, r.station());
        assertEquals("src/A.java", r.label());
        assertEquals("b/A.java", c("Read", "{\"file_path\":\"/a/b/A.java\"}").label());
    }

    @Test
    void fileCommandsAreFiles() throws Exception {
        assertEquals(Stations.FILES, bash("sed -i 's/a/b/' x.txt"));
        assertEquals(Stations.FILES, bash("find . -name '*.tmp' -delete"));
        assertEquals(Stations.FILES, bash("cd /x && ls -la"));
    }

    @Test
    void networkCommandsAreWeb() throws Exception {
        assertEquals(Stations.WEB, bash("curl -s https://example.com"));
        assertEquals(Stations.WEB, bash("git push origin main"));
        assertEquals(Stations.WEB, bash("echo $(gh pr list)"));
        assertEquals(Stations.SHELL, bash("git status"));
    }

    @Test
    void otherCommandsAreShellWithDescriptionLabel() throws Exception {
        assertEquals(Stations.SHELL, bash("python -c \"print(1)\""));
        var r = c("Bash", "{\"command\":\"make\",\"description\":\"Build it\"}");
        assertEquals("Build it", r.label());
    }

    @Test
    void agentSkillAndYou() throws Exception {
        assertEquals(Stations.AGENTS, c("Agent", "{\"description\":\"scan\"}").station());
        var s = c("Skill", "{\"skill\":\"commit\"}");
        assertEquals(Stations.SKILLS, s.station());
        assertEquals("commit", s.label());
        assertEquals(Stations.YOU, c("AskUserQuestion", "{}").station());
    }

    @Test
    void mcpServers() throws Exception {
        assertEquals(Stations.BROWSER, c("mcp__claude-in-chrome__navigate", "{}").station());
        assertEquals(Stations.BROWSER, c("mcp__playwright__browser_navigate", "{}").station());
        assertEquals(Stations.BROWSER, c("mcp__chrome-devtools__take_snapshot", "{}").station());
        assertEquals(Stations.WEB, c("mcp__brave-search__brave_web_search", "{}").station());
        assertEquals(Stations.WEB, c("mcp__exa__web_search_exa", "{}").station());
        assertEquals(Stations.MEMORY, c("mcp__memory__search", "{}").station());
    }

    @Test
    void webFetchLabelIsHostOnly() throws Exception {
        assertEquals("example.com", c("WebFetch", "{\"url\":\"https://u:p@example.com/a?b=1\"}").label());
    }

    @Test
    void nullInputDoesNotThrow() {
        assertEquals(Stations.FILES, Classifier.classify("Read", null).station());
    }
}
