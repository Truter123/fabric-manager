package dev.kamil.fabric.session;

import dev.kamil.fabric.claude.live.LiveBoard;
import dev.kamil.fabric.claude.live.Stations;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;
import java.util.function.LongSupplier;
import javafx.animation.AnimationTimer;
import javafx.geometry.Insets;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

/** Right panel: the selected Claude tab's live map (ten stations around the model) and its recent-calls feed. */
public final class LiveMapPanel extends VBox {

    /** Fixed: the panel never takes its width from its content, so it cannot grow by itself. */
    public static final double PANEL_WIDTH = 360;
    static final double MAP_HEIGHT = 310;
    static final double MAP_MIN_HEIGHT = 220;
    /** Radius of a station circle; the longest name ("browser") fits at {@link #LABEL_FONT}. */
    private static final double STATION = 24;
    private static final Font LABEL_FONT = Font.font(11);

    private static final Color BORDER = Color.web("#3b3d42");
    private static final Color TEXT = Color.web("#dfe1e5");
    private static final Color ACCENT = Color.web("#548af7");
    private static final Color GREEN = Color.web("#73bd79");
    private static final Color AMBER = Color.web("#e2b85c");
    private static final Color RED = Color.web("#f8697a");
    private static final Color RAISED = Color.web("#2b2d30");

    /** Where the map sits on the canvas at its current size. */
    private record Geometry(double cx, double cy, double rx, double ry, double ring) {

        static Geometry of(double width, double height) {
            double rx = Math.max(STATION, width / 2 - STATION - 12);
            double ry = Math.max(STATION, height / 2 - STATION - 18);
            double ring = Math.max(26, Math.min(40, Math.min(rx, ry) * 0.4));
            return new Geometry(width / 2, height / 2 + 6, rx, ry, ring);
        }

        double[] pos(int i) {
            double a = -Math.PI / 2 + 2 * Math.PI * i / Stations.values().length;
            return new double[] {cx + rx * Math.cos(a), cy + ry * Math.sin(a)};
        }
    }

    private final TabPane tabs;
    private final Function<Tab, Optional<LiveBoard>> boardOf;
    private final Function<Tab, OptionalDouble> contextOf;
    private final LongSupplier clock;
    private final Canvas canvas = new Canvas();
    /** Holds the canvas and gives it its size; the canvas is unmanaged so it never pushes the panel wider. */
    private final Pane map = new Pane(canvas) {
        @Override
        protected void layoutChildren() {
            canvas.setWidth(getWidth());
            canvas.setHeight(getHeight());
            draw();
        }
    };
    private final VBox feed = new VBox(2);
    private final Label emptyLabel = new Label("No Claude activity in this tab");
    private final AnimationTimer timer = new AnimationTimer() {
        @Override
        public void handle(long nanos) {
            tick();
        }
    };
    private boolean timerOn;
    private LiveMapView view = LiveMapView.none();

    public LiveMapPanel(TabPane tabs, Function<Tab, Optional<LiveBoard>> boardOf,
            Function<Tab, OptionalDouble> contextOf, LongSupplier clock) {
        this.tabs = tabs;
        this.boardOf = boardOf;
        this.contextOf = contextOf;
        this.clock = clock;
        getStyleClass().add("live-panel");
        setMinWidth(PANEL_WIDTH);
        setPrefWidth(PANEL_WIDTH);
        setMaxWidth(PANEL_WIDTH);
        setMinHeight(0);
        setPadding(new Insets(8));
        setSpacing(8);
        canvas.setManaged(false);
        map.setMinHeight(MAP_MIN_HEIGHT);
        map.setPrefHeight(MAP_HEIGHT);
        map.setMaxHeight(MAP_HEIGHT);
        emptyLabel.getStyleClass().add("live-empty");
        feed.getStyleClass().add("live-feed");
        // The feed takes the height that is left; rows that do not fit (the oldest) are cut, not drawn over
        // whatever is below the panel.
        feed.setMinHeight(0);
        var clip = new Rectangle();
        clip.widthProperty().bind(feed.widthProperty());
        clip.heightProperty().bind(feed.heightProperty());
        feed.setClip(clip);
        VBox.setVgrow(feed, Priority.ALWAYS);
        getChildren().addAll(map, emptyLabel, feed);
        sceneProperty().addListener((o, was, now) -> updateTimer());
        visibleProperty().addListener((o, was, now) -> updateTimer());
        tabs.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> refresh());
        refresh();
    }

    /** The view model last shown; {@link LiveMapView#empty()} for a tab without a board. */
    public LiveMapView view() {
        return view;
    }

    /** Recomputes the view for the selected tab, rebuilds the feed and redraws once (FX thread). */
    public void refresh() {
        var tab = tabs.getSelectionModel().getSelectedItem();
        var board = tab == null ? Optional.<LiveBoard>empty() : boardOf.apply(tab);
        view = board.isEmpty() ? LiveMapView.none()
                : LiveMapView.of(board.get(), contextOf.apply(tab), clock.getAsLong());
        boolean empty = view.empty();
        emptyLabel.setVisible(empty);
        emptyLabel.setManaged(empty);
        map.setVisible(!empty);
        map.setManaged(!empty);
        feed.getChildren().clear();
        for (var row : view.rows()) {
            var label = new Label(row.text());
            label.getStyleClass().add("live-row");
            label.getStyleClass().add(switch (row.glyph()) {
                case "●" -> "live-row-run";
                case "✕" -> "live-row-err";
                default -> "live-row-ok";
            });
            feed.getChildren().add(label);
        }
        draw();
        updateTimer();
    }

    private void tick() {
        var tab = tabs.getSelectionModel().getSelectedItem();
        var board = tab == null ? Optional.<LiveBoard>empty() : boardOf.apply(tab);
        view = board.isEmpty() ? LiveMapView.none()
                : LiveMapView.of(board.get(), contextOf.apply(tab), clock.getAsLong());
        draw();
        updateTimer();
    }

    private void updateTimer() {
        boolean want = getScene() != null && isVisible() && view.animating();
        if (want && !timerOn) {
            timer.start();
        } else if (!want && timerOn) {
            timer.stop();
        }
        timerOn = want;
    }

    private void draw() {
        var g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        g.clearRect(0, 0, w, h);
        if (view.empty() || w < 1 || h < 1) {
            return;
        }
        var geo = Geometry.of(w, h);
        g.setFont(LABEL_FONT);
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.CENTER);
        int maxUses = view.stations().values().stream().mapToInt(LiveMapView.StationView::uses).max().orElse(0);
        var all = Stations.values();
        for (int i = 0; i < all.length; i++) {
            spoke(g, geo, view.stations().get(all[i]), geo.pos(i), maxUses);
        }
        for (int i = 0; i < all.length; i++) {
            station(g, view.stations().get(all[i]), geo.pos(i));
        }
        centre(g, geo);
    }

    private void spoke(GraphicsContext g, Geometry geo, LiveMapView.StationView s, double[] p, int maxUses) {
        double width = maxUses == 0 ? 1 : 1 + 4.0 * s.uses() / maxUses;
        g.setStroke(s.uses() > 0 ? ACCENT.deriveColor(0, 1, 1, 0.55) : BORDER);
        g.setLineWidth(width);
        g.strokeLine(geo.cx(), geo.cy(), p[0], p[1]);
        var pulse = s.pulse();
        if (pulse != null) {
            double t = pulse.kind() == LiveMapView.PulseKind.OUT ? pulse.progress() : 1 - pulse.progress();
            g.setFill(pulse.kind() == LiveMapView.PulseKind.ERR ? RED : GREEN);
            g.fillOval(geo.cx() + (p[0] - geo.cx()) * t - 4, geo.cy() + (p[1] - geo.cy()) * t - 4, 8, 8);
        }
    }

    private void station(GraphicsContext g, LiveMapView.StationView s, double[] p) {
        g.setFill(RAISED);
        g.setStroke(s.active() ? GREEN : s.uses() > 0 ? ACCENT : BORDER);
        g.setLineWidth(s.active() ? 3 : 1.5);
        g.fillOval(p[0] - STATION, p[1] - STATION, 2 * STATION, 2 * STATION);
        g.strokeOval(p[0] - STATION, p[1] - STATION, 2 * STATION, 2 * STATION);
        g.setFill(TEXT);
        g.fillText(s.station().name().toLowerCase(), p[0], p[1]);
        if (!s.badge().isEmpty()) {
            g.setFill(GREEN);
            g.fillText(s.badge(), p[0], p[1] - STATION - 9);
        }
        if (s.faults() > 0) {
            // On the rim, up and to the right: clear of the name inside the circle.
            double fx = p[0] + STATION * 0.75;
            double fy = p[1] - STATION * 0.85;
            g.setFill(RED);
            g.fillOval(fx - 8, fy - 8, 16, 16);
            g.setFill(Color.BLACK);
            g.fillText(String.valueOf(s.faults()), fx, fy);
        }
    }

    private void centre(GraphicsContext g, Geometry geo) {
        double ring = geo.ring();
        g.setFill(RAISED);
        g.fillOval(geo.cx() - ring + 6, geo.cy() - ring + 6, 2 * ring - 12, 2 * ring - 12);
        g.setLineWidth(5);
        g.setStroke(BORDER);
        g.strokeOval(geo.cx() - ring, geo.cy() - ring, 2 * ring, 2 * ring);
        if (view.context().isPresent()) {
            g.setStroke(switch (view.band()) {
                case RED -> RED;
                case AMBER -> AMBER;
                default -> GREEN;
            });
            double pct = Math.max(0, Math.min(100, view.context().getAsDouble()));
            g.strokeArc(geo.cx() - ring, geo.cy() - ring, 2 * ring, 2 * ring, 90, -3.6 * pct, ArcType.OPEN);
        }
        g.setFill(TEXT);
        g.fillText("CLAUDE", geo.cx(), geo.cy());
    }
}
