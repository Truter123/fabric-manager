package dev.kamil.fabric.session;

import dev.kamil.fabric.claude.live.LiveBoard;
import dev.kamil.fabric.claude.live.LiveBoard.Entry;
import dev.kamil.fabric.claude.live.LiveBoard.Status;
import dev.kamil.fabric.claude.live.Stations;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/** Pure view model of one live map: what each station shows, the feed rows and the context ring band. */
public record LiveMapView(boolean empty, Map<Stations, StationView> stations, List<Row> rows, Band band,
        OptionalDouble context) {

    public static final int MAX_ROWS = 16;
    public static final long PULSE_MILLIS = 800;
    public static final double AMBER_AT = 70;
    public static final double RED_AT = 90;

    public enum Band { NORMAL, AMBER, RED }

    public enum PulseKind { OUT, BACK, ERR }

    /** A dot travelling along a spoke; progress runs 0 to 1 over {@link #PULSE_MILLIS}. */
    public record Pulse(PulseKind kind, double progress) {
    }

    /** One station: running calls, faults, total uses (spoke width) and the pulse, null when idle. */
    public record StationView(Stations station, int running, int faults, int uses, Pulse pulse) {

        /** {@code ×N} from two running calls up; one running call is shown by the active state alone. */
        public String badge() {
            return running >= 2 ? "×" + running : "";
        }

        public boolean active() {
            return running > 0;
        }
    }

    /** One feed row; {@code more} is the number of further OK calls folded into it. */
    public record Row(String glyph, Stations station, String label, int more) {

        public String text() {
            return glyph + " " + station.name().toLowerCase() + "  " + label + (more > 0 ? " +" + more : "");
        }
    }

    public static LiveMapView none() {
        return new LiveMapView(true, Map.of(), List.of(), Band.NORMAL, OptionalDouble.empty());
    }

    public static LiveMapView of(LiveBoard board, OptionalDouble context, long now) {
        var entries = board.entries();
        var views = new EnumMap<Stations, StationView>(Stations.class);
        var running = new EnumMap<Stations, Integer>(Stations.class);
        var pulses = new EnumMap<Stations, Pulse>(Stations.class);
        var pulseAt = new EnumMap<Stations, Long>(Stations.class);
        for (var e : entries) {
            if (e.status() == Status.RUN) {
                running.merge(e.station(), 1, Integer::sum);
            }
            pulse(e.station(), e.startedAt(), PulseKind.OUT, now, pulses, pulseAt);
            if (e.status() != Status.RUN && e.endedAt() > 0) {
                pulse(e.station(), e.endedAt(), e.status() == Status.ERR ? PulseKind.ERR : PulseKind.BACK, now,
                        pulses, pulseAt);
            }
        }
        var counts = board.counts();
        var faults = board.faults();
        for (var s : Stations.values()) {
            views.put(s, new StationView(s, running.getOrDefault(s, 0), faults.getOrDefault(s, 0),
                    counts.getOrDefault(s, 0), pulses.get(s)));
        }
        return new LiveMapView(false, Collections.unmodifiableMap(views), rows(entries), band(context), context);
    }

    private static void pulse(Stations s, long at, PulseKind kind, long now, Map<Stations, Pulse> pulses,
            Map<Stations, Long> pulseAt) {
        long age = now - at;
        if (age < 0 || age >= PULSE_MILLIS || pulseAt.getOrDefault(s, Long.MIN_VALUE) > at) {
            return;
        }
        pulseAt.put(s, at);
        pulses.put(s, new Pulse(kind, (double) age / PULSE_MILLIS));
    }

    /** Newest first, at most {@link #MAX_ROWS}; consecutive OK entries at one station fold into one row. */
    static List<Row> rows(List<Entry> entries) {
        var folded = new ArrayList<Row>();
        Entry prev = null;
        for (var e : entries) {
            if (prev != null && e.status() == Status.OK && prev.status() == Status.OK
                    && e.station() == prev.station()) {
                var last = folded.remove(folded.size() - 1);
                folded.add(new Row(last.glyph(), e.station(), e.label(), last.more() + 1));
            } else {
                folded.add(new Row(glyph(e.status()), e.station(), e.label(), 0));
            }
            prev = e;
        }
        Collections.reverse(folded);
        return List.copyOf(folded.subList(0, Math.min(MAX_ROWS, folded.size())));
    }

    static String glyph(Status s) {
        return switch (s) {
            case RUN -> "●";
            case OK -> "·";
            case ERR -> "✕";
        };
    }

    static Band band(OptionalDouble context) {
        if (context.isEmpty()) {
            return Band.NORMAL;
        }
        double c = context.getAsDouble();
        return c >= RED_AT ? Band.RED : c >= AMBER_AT ? Band.AMBER : Band.NORMAL;
    }

    /** True while something moves: a pulse. A running call is a static ring and needs no frames. */
    public boolean animating() {
        return stations.values().stream().anyMatch(s -> s.pulse() != null);
    }
}
