/*
 * Java port of `classify` and `classifyBash` from lot-map hooks/map.ts.
 * Source: https://github.com/alexeyw/lot-map
 *
 * MIT License
 *
 * Copyright (c) 2026 Aleksei Volodin
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation
 * the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
 * to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 * THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
 * CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
 * IN THE SOFTWARE.
 */
package dev.kamil.fabric.claude.live;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Maps one tool call to a station and a short label. Pure. */
public final class Classifier {

    /** The station a call belongs to and what to call it on the map. */
    public record Classified(Stations station, String label) { }

    /** lot-map's Setup options that matter here; no settings UI. */
    public record Config(Set<String> memoryServers, List<String> memoryPaths, List<String> memoryCommands) {
        public static final Config DEFAULT = new Config(Set.of("memory"), List.of(), List.of());
    }

    private static final Pattern HOST = Pattern.compile(
            "^(?:[\\p{L}\\p{N}.-]+|\\[[0-9a-f:.]+\\])(?::\\d+)?$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern URL_PARTS = Pattern.compile(
            "^(?:([a-z][a-z0-9+.-]*)://)?(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern URL_SCHEME = Pattern.compile("^[a-z]+:", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEMORY_PATH = Pattern.compile("/\\.claude/projects/[^/]+/memory/");
    private static final Pattern MCP = Pattern.compile("^mcp__([^_].*?)__(.+)$");
    private static final Pattern SPLIT = Pattern.compile("&&|\\|\\||;|\\||\\n");
    private static final Pattern SPLIT_DEEP = Pattern.compile("&&|\\|\\||;|\\||\\n|\\$\\(|`|\\(|\\)");
    private static final Pattern ASSIGNMENT = Pattern.compile("^[A-Za-z_]\\w*=.*", Pattern.DOTALL);
    private static final Pattern STEM = Pattern.compile("\\.[a-z0-9]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEPARATOR = Pattern.compile("^[-_.].*", Pattern.DOTALL);
    private static final Pattern ID = Pattern.compile("^[\\w-]{1,24}$");
    private static final Pattern CONTROL = Pattern.compile(
            "[\\u0000-\\u001f\\u007f-\\u009f\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]+");

    private static final Set<String> FILE_WORDS = Set.of("cat", "head", "tail", "sed", "grep", "rg", "find", "ls",
            "wc", "cp", "mv", "mkdir", "touch", "diff", "cmp", "sort", "uniq", "cut", "tr", "awk", "tee", "stat",
            "file", "du", "tree", "ln", "basename", "dirname", "realpath", "jq");
    private static final Set<String> NEUTRAL_WORDS = Set.of("echo", "printf", "cd", "export", "true", "set", "pwd",
            "sleep", "which", "test", "[");
    private static final Set<String> NET_WORDS = Set.of("curl", "wget", "gh", "ssh", "scp", "sftp", "ftp", "rsync",
            "nc", "ncat", "telnet", "ping", "dig", "nslookup");
    private static final Map<String, Set<String>> NET_SUBCOMMANDS = Map.ofEntries(
            Map.entry("git", Set.of("push", "pull", "fetch", "clone", "ls-remote")),
            Map.entry("npm", Set.of("install", "i", "ci", "add", "update", "publish", "view", "audit")),
            Map.entry("pnpm", Set.of("install", "i", "add", "update", "publish")),
            Map.entry("yarn", Set.of("install", "add", "upgrade", "publish")),
            Map.entry("bun", Set.of("install", "add", "update", "publish")),
            Map.entry("pip", Set.of("install", "download")),
            Map.entry("pip3", Set.of("install", "download")),
            Map.entry("docker", Set.of("pull", "push", "login")),
            Map.entry("brew", Set.of("install", "update", "upgrade", "fetch")),
            Map.entry("cargo", Set.of("install", "fetch", "publish", "update")));
    private static final Set<String> RUNNERS = Set.of("python", "python3", "bash", "sh", "zsh", "node");

    private Classifier() { }

    public static Classified classify(String tool, JsonNode input) {
        return classify(tool, input, Config.DEFAULT);
    }

    public static Classified classify(String tool, JsonNode input, Config config) {
        tool = tool == null ? "" : tool;
        switch (tool) {
            case "Read", "Write", "Edit", "NotebookEdit" -> {
                var path = str(input, "file_path");
                if (path.isEmpty()) {
                    path = str(input, "notebook_path");
                }
                var label = lastTwo(path);
                return new Classified(isMemoryPath(path, config) ? Stations.MEMORY : Stations.FILES,
                        label.isEmpty() ? tool : label);
            }
            case "Grep", "Glob" -> {
                return new Classified(Stations.FILES, tool);
            }
            case "Bash" -> {
                return classifyBash(str(input, "command"), str(input, "description"), config);
            }
            case "WebFetch" -> {
                return new Classified(Stations.WEB, hostOf(str(input, "url")));
            }
            case "WebSearch" -> {
                return new Classified(Stations.WEB, "web search");
            }
            case "Artifact" -> {
                return new Classified(Stations.WEB, "artifact");
            }
            case "Agent" -> {
                var d = str(input, "description");
                return new Classified(Stations.AGENTS, d.isEmpty() ? "subagent" : d);
            }
            case "Workflow" -> {
                return new Classified(Stations.AGENTS, "workflow");
            }
            case "SendMessage", "TaskStop" -> {
                return new Classified(Stations.AGENTS, tool);
            }
            case "Skill" -> {
                var s = str(input, "skill");
                return new Classified(Stations.SKILLS, s.isEmpty() ? "skill" : s);
            }
            case "ToolSearch" -> {
                return new Classified(Stations.SKILLS, "loading tools");
            }
            case "AskUserQuestion" -> {
                return new Classified(Stations.YOU, "question for you");
            }
            case "SendUserFile" -> {
                return new Classified(Stations.YOU, "file for you");
            }
            default -> { }
        }
        var m = MCP.matcher(tool);
        if (!m.matches()) {
            return new Classified(Stations.SHELL, tool);
        }
        var server = m.group(1);
        var spaced = m.group(2).replace('_', ' ');
        if (config.memoryServers().contains(server)) {
            var id = input == null ? null : input.get("id");
            var suffix = "";
            if (id != null && (id.isNumber() || (id.isTextual() && ID.matcher(id.asText()).matches()))) {
                suffix = " #" + id.asText();
            }
            return new Classified(Stations.MEMORY, spaced + suffix);
        }
        if (isBrowserServer(server)) {
            var url = str(input, "url");
            return new Classified(Stations.BROWSER,
                    !url.isEmpty() && URL_SCHEME.matcher(url).find() ? hostOf(url) : spaced);
        }
        if (server.equals("terminal")) {
            return new Classified(Stations.SHELL, spaced);
        }
        if (server.equals("visualize") || server.startsWith("ccd_")) {
            return new Classified(Stations.YOU, spaced);
        }
        if (server.equals("plugin-authoring")) {
            return new Classified(Stations.SKILLS, spaced);
        }
        return new Classified(Stations.WEB, server + ": " + spaced);
    }

    /** A server that drives a browser: Claude's own, Playwright, Puppeteer, Chrome DevTools, also as a plugin server. */
    static boolean isBrowserServer(String server) {
        var s = server.toLowerCase(java.util.Locale.ROOT);
        return s.contains("browser") || s.contains("chrome") || s.contains("playwright") || s.contains("puppeteer");
    }

    static Classified classifyBash(String command, String description, Config config) {
        var lines = segments(command, false);
        var label = description.trim();
        if (label.isEmpty()) {
            label = lines.isEmpty() ? "shell" : base(lines.get(0).get(0));
        }
        for (var words : lines) {
            var head = base(words.get(0));
            var script = RUNNERS.contains(head) && words.size() > 1 ? base(words.get(1)) : "";
            for (var c : config.memoryCommands()) {
                if (named(head, c) || named(script, c)) {
                    return new Classified(Stations.MEMORY, memoryLabel(words, config));
                }
            }
        }
        for (var words : segments(command, true)) {
            var head = base(words.get(0));
            var subs = NET_SUBCOMMANDS.get(head);
            if (NET_WORDS.contains(head) || (subs != null && words.size() > 1 && subs.contains(words.get(1)))) {
                return new Classified(Stations.WEB, label);
            }
        }
        var real = lines.stream().filter(w -> !NEUTRAL_WORDS.contains(base(w.get(0)))).toList();
        if (!real.isEmpty() && real.stream().allMatch(w -> FILE_WORDS.contains(base(w.get(0))))) {
            return new Classified(isMemoryPath(command, config) ? Stations.MEMORY : Stations.FILES, label);
        }
        return new Classified(Stations.SHELL, label);
    }

    /** A label as it may be shown: no control characters or direction marks, at most {@code max} characters. */
    public static String clean(String label, int max) {
        var text = CONTROL.matcher(label).replaceAll(" ").replaceAll(" {2,}", " ").trim();
        return text.length() > max ? text.substring(0, max - 1) + "…" : text;
    }

    private static String memoryLabel(List<String> words, Config config) {
        var head = base(words.get(0));
        if (config.memoryCommands().contains(head)) {
            return head;
        }
        return stem(base(RUNNERS.contains(head) && words.size() > 1 ? words.get(1) : words.get(0)));
    }

    private static boolean isMemoryPath(String path, Config config) {
        return MEMORY_PATH.matcher(path).find() || config.memoryPaths().stream().anyMatch(path::contains);
    }

    private static String lastTwo(String path) {
        var parts = new ArrayList<String>();
        for (var p : path.split("/")) {
            if (!p.isEmpty()) {
                parts.add(p);
            }
        }
        return String.join("/", parts.subList(Math.max(0, parts.size() - 2), parts.size()));
    }

    /** Only the host: a login, a password, a path or a query never reach a label. */
    static String hostOf(String url) {
        var parts = URL_PARTS.matcher(url);
        var scheme = "";
        var rest = url;
        if (parts.matches()) {
            scheme = parts.group(1) == null ? "" : parts.group(1);
            rest = parts.group(2);
        }
        int end = -1;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        var first = end < 0 ? rest : rest.substring(0, end);
        var beyond = end < 0 ? "" : rest.substring(end);
        var host = first.substring(first.lastIndexOf('@') + 1);
        if (!first.contains("@") && first.contains(":") && beyond.contains("@")) {
            if (first.matches(".*:\\d+$")) {
                host = "";
            } else {
                host = rest.substring(rest.lastIndexOf('@') + 1).split("[/?#]", -1)[0];
            }
        }
        return HOST.matcher(host).matches() ? host.substring(0, Math.min(40, host.length())) : scheme;
    }

    /** The words of each command in a shell line, leading assignments taken off. Quotes stay. */
    private static List<List<String>> segments(String command, boolean deep) {
        var out = new ArrayList<List<String>>();
        for (var part : (deep ? SPLIT_DEEP : SPLIT).split(command, -1)) {
            var words = new ArrayList<String>();
            for (var w : part.trim().split("\\s+")) {
                if (!w.isEmpty()) {
                    words.add(w);
                }
            }
            int i = 0;
            while (i < words.size() && ASSIGNMENT.matcher(words.get(i)).matches()) {
                i++;
            }
            var rest = words.subList(i, words.size());
            if (!rest.isEmpty()) {
                out.add(List.copyOf(rest));
            }
        }
        return out;
    }

    private static String base(String word) {
        var w = word.replace("\"", "").replace("'", "");
        return w.substring(w.lastIndexOf('/') + 1);
    }

    private static String stem(String name) {
        return STEM.matcher(name).replaceFirst("");
    }

    /** A name is the command itself or begins with it and a separator: `recall` names `recall-sync.py`. */
    private static boolean named(String name, String command) {
        var s = stem(name);
        return s.equals(command)
                || (s.startsWith(command) && SEPARATOR.matcher(s.substring(command.length())).matches());
    }

    private static String str(JsonNode input, String field) {
        var n = input == null ? null : input.get(field);
        return n != null && n.isTextual() ? n.asText() : "";
    }
}
