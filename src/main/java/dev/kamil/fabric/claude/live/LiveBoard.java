package dev.kamil.fabric.claude.live;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure state of one tab's live map: recent tool calls, per-tool counts, faults and running subagents. */
public final class LiveBoard {

    public static final int MAX_ENTRIES = 80;
    public static final int MAX_AGENTS = 12;

    public enum Status { RUN, OK, ERR }

    /** One tool call with the station it belongs to and its label. */
    public record Entry(String toolUseId, String agentId, String tool, Stations station,
            String label, Status status, long startedAt, long endedAt, String error) {

        Entry settled(Status newStatus, long at, String newError) {
            return new Entry(toolUseId, agentId, tool, station, label, newStatus, startedAt, at, newError);
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<Stations, Integer> counts = new LinkedHashMap<>();
    private final Map<Stations, Integer> faults = new LinkedHashMap<>();
    private final Set<String> agents = new LinkedHashSet<>();

    public void accept(FeedEvent e, long nowMillis) {
        if (e == null || e.event() == null) {
            return;
        }
        switch (e.event()) {
            case "PreToolUse" -> {
                int dup = indexOf(e.toolUseId());
                if (dup >= 0 && entries.get(dup).status() == Status.RUN) {
                    return;
                }
                var c = Classifier.classify(e.tool(), e.input());
                add(new Entry(e.toolUseId(), e.agentId(), e.tool(), c.station(), c.label(), Status.RUN,
                        nowMillis, 0, null));
                counts.merge(c.station(), 1, Integer::sum);
            }
            case "PostToolUse" -> {
                int i = indexOf(e.toolUseId());
                if (i >= 0) {
                    entries.set(i, entries.get(i).settled(Status.OK, nowMillis, null));
                }
            }
            case "PostToolUseFailure" -> {
                int i = indexOf(e.toolUseId());
                if (i >= 0) {
                    var old = entries.get(i);
                    entries.set(i, old.settled(Status.ERR, nowMillis, e.error()));
                    faults.merge(old.station(), 1, Integer::sum);
                }
            }
            case "UserPromptSubmit" -> {
                faults.clear();
                // An interrupted turn (Esc) sends neither PostToolUse nor Stop: this prompt proves its calls are over.
                settleRunning(null, nowMillis);
                add(new Entry(null, null, "you", Stations.YOU, "message", Status.OK, nowMillis, nowMillis, null));
            }
            case "SubagentStart" -> {
                if (e.agentId() != null) {
                    agents.remove(e.agentId());
                    agents.add(e.agentId());
                    while (agents.size() > MAX_AGENTS) {
                        agents.remove(agents.iterator().next());
                    }
                }
            }
            case "SubagentStop" -> {
                if (e.agentId() != null) {
                    agents.remove(e.agentId());
                    settleRunning(e.agentId(), nowMillis);
                }
            }
            case "Stop" -> settleRunning(null, nowMillis);
            default -> { }
        }
    }

    public void acceptLines(List<String> lines, long now) {
        for (var line : lines) {
            FeedEvent.parse(line).ifPresent(ev -> accept(ev, now));
        }
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public Map<Stations, Integer> counts() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(counts));
    }

    public Map<Stations, Integer> faults() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(faults));
    }

    public Set<String> runningAgents() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(agents));
    }

    public List<Entry> running() {
        return entries.stream().filter(en -> en.status() == Status.RUN).toList();
    }

    private void add(Entry entry) {
        entries.add(entry);
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(0);
        }
    }

    private int indexOf(String toolUseId) {
        if (toolUseId == null) {
            return -1;
        }
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (toolUseId.equals(entries.get(i).toolUseId())) {
                return i;
            }
        }
        return -1;
    }

    private void settleRunning(String agentId, long at) {
        for (int i = 0; i < entries.size(); i++) {
            var en = entries.get(i);
            if (en.status() == Status.RUN && java.util.Objects.equals(en.agentId(), agentId)) {
                entries.set(i, en.settled(Status.OK, at, null));
            }
        }
    }
}
