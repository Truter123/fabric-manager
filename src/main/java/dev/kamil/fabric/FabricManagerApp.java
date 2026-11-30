package dev.kamil.fabric;

import dev.kamil.fabric.quotes.QuoteBar;
import dev.kamil.fabric.processes.ProcessesWindow;
import dev.kamil.fabric.git.ChangesWindow;
import dev.kamil.fabric.git.GitBranch;
import dev.kamil.fabric.git.GitRepo;
import dev.kamil.fabric.session.Account;
import dev.kamil.fabric.session.AgentsPanel;
import dev.kamil.fabric.session.OverviewGrid;
import dev.kamil.fabric.session.HistoryWindow;
import dev.kamil.fabric.session.ProjectPicker;
import dev.kamil.fabric.claude.ClaudeEvents;
import dev.kamil.fabric.claude.Notifier;
import dev.kamil.fabric.claude.usage.CodeBlocks;
import dev.kamil.fabric.claude.usage.SessionTranscripts;
import dev.kamil.fabric.claude.usage.TranscriptMarkdown;
import dev.kamil.fabric.claude.usage.TranscriptUsage;
import dev.kamil.fabric.claude.usage.QuotaClient;
import dev.kamil.fabric.claude.usage.UsageView;
import dev.kamil.fabric.ssh.SshConfig;
import dev.kamil.fabric.ssh.SshHostStore;
import dev.kamil.fabric.ssh.SshPicker;
import dev.kamil.fabric.session.Database;
import dev.kamil.fabric.settings.AppSettings;
import dev.kamil.fabric.settings.SettingsWindow;
import dev.kamil.fabric.session.RecentProjects;
import dev.kamil.fabric.session.SessionSidebar;
import dev.kamil.fabric.session.SessionStore;
import dev.kamil.fabric.session.Tool;
import dev.kamil.fabric.terminal.CommandPicker;
import dev.kamil.fabric.terminal.TerminalTab;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.image.Image;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

/**
 * FabricManager: tabbed terminal for Claude Code and other AI CLIs.
 *
 * <p>Ctrl+Shift+N: project picker, Ctrl+Shift+T: new shell tab in the current directory,
 * Ctrl+Shift+W: close tab, Ctrl+Shift+A: toggle the agents panel,
 * Ctrl+Shift+H: git history of the current tab's repository,
 * Ctrl+Tab / Ctrl+Shift+Tab: next / previous tab. Shift+Tab and Tab go to the tool,
 * Shift+Enter: new line in the prompt.
 */
public final class FabricManagerApp extends Application {

    private final TabPane tabs = new TabPane();
    private final Database db = Database.standard().migrate();
    private QuoteBar quoteBar;
    private static final String ALWAYS_ON_TOP = "window.alwaysOnTop";
    private final AppSettings settings = AppSettings.use(new AppSettings(db));
    private final RecentProjects recent = new RecentProjects(db,
            Path.of(System.getProperty("user.home")).resolve(".config/fabric-manager/recent")).load();
    private final SessionStore store = new SessionStore(db);
    private final TerminalTab.Lifecycle lifecycle = new TerminalTab.Lifecycle() {
        @Override
        public void started(String sessionId, Path directory, Tool tool, Account account, String title) {
            Dialogs.logFailure(() -> store.started(sessionId, directory, tool, account, title));
        }

        @Override
        public void renamed(String sessionId, String title) {
            Dialogs.logFailure(() -> store.renamed(sessionId, title));
        }

        @Override
        public void activityChanged(String sessionId) {
            sidebar.refresh();
            refreshViews();
        }

        @Override
        public void ended(String sessionId) {
            Dialogs.logFailure(() -> store.ended(sessionId));
        }
    };
    private final java.util.List<dev.kamil.fabric.terminal.TerminalWindow> shellWindows = new java.util.ArrayList<>();
    private final BorderPane root = new BorderPane(tabs);
    private final dev.kamil.fabric.toast.Toasts toasts = new dev.kamil.fabric.toast.Toasts();
    private final Notifier notifier = Notifier.system(
            (title, text) -> Platform.runLater(() -> toasts.show(title, text)));
    private dev.kamil.fabric.water.WaterReminder waterReminder;
    private SessionSidebar sidebar;
    private AgentsPanel agentsPanel;
    private dev.kamil.fabric.session.LiveMapPanel liveMapPanel;
    private final dev.kamil.fabric.claude.live.LiveBoards liveBoards = new dev.kamil.fabric.claude.live.LiveBoards();
    private OverviewGrid overview;
    private final javafx.scene.control.Label statusText = new javafx.scene.control.Label();
    private final java.util.Map<String, String> contextLabels = new java.util.concurrent.ConcurrentHashMap<>();
    private Stage stage;
    private ClaudeEvents.Watcher watcher;
    private final SshHostStore sshHosts = new SshHostStore(db);
    private final QuotaClient quotaClient = new QuotaClient();
    private final UsageView usageView = new UsageView();
    private final java.util.Map<String, TranscriptUsage> transcripts = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ScheduledExecutorService usageTimer =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                var thread = new Thread(r, "usage-refresh");
                thread.setDaemon(true);
                return thread;
            });
    private Path lastDirectory = Path.of(System.getProperty("user.home"));

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        tabs.setTabDragPolicy(TabPane.TabDragPolicy.REORDER);
        // No tabs: the window stays open as the main menu (sidebar buttons and shortcuts).
        var empty = new javafx.scene.control.Label("""
            Ctrl+Shift+N   new session (pick a project)
            Ctrl+Shift+T   shell
            Ctrl+Shift+P   processes
            Ctrl+Shift+Q   quotes
            F1             all keys""");
        empty.getStyleClass().add("empty-hint");
        empty.visibleProperty().bind(javafx.beans.binding.Bindings.isEmpty(tabs.getTabs()));
        empty.setMouseTransparent(true);
        var statusBar = new javafx.scene.layout.HBox(statusText);
        statusBar.getStyleClass().add("status-line");
        statusBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        statusBar.setMinHeight(22);
        statusBar.setPrefHeight(22);
        statusBar.setMaxHeight(22);
        overview = new OverviewGrid(tabs, contextLabels::get, () -> {
            if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                tab.focus();
            }
        });
        quoteBar = new QuoteBar(db);
        javafx.scene.layout.StackPane.setAlignment(toasts, javafx.geometry.Pos.TOP_RIGHT);
        root.setCenter(new BorderPane(new javafx.scene.layout.StackPane(tabs, empty, overview, toasts), quoteBar,
                null, statusBar, null));
        sidebar = new SessionSidebar(tabs);
        sidebar.setOnHistory(tab -> openHistory(tab.directory()));
        sidebar.setOnFuse(this::fuse);
        sidebar.setOnDuplicate(this::duplicate);
        sidebar.setOnPin((tab, pinned) ->
                Dialogs.attempt(stage, "Cannot pin the session", () -> store.setPinned(tab.sessionId(), pinned)));
        sidebar.setOnNewInProject(dir -> open(Tool.defaultTool(), dir, recent.accountFor(dir)));
        sidebar.setUsageView(usageView, usageView.summaryProperty());
        root.setLeft(sidebar);
        agentsPanel = new AgentsPanel(tabs, contextLabels::get);
        liveMapPanel = new dev.kamil.fabric.session.LiveMapPanel(tabs,
                tab -> tab instanceof TerminalTab t ? liveBoards.get(t.sessionId()) : java.util.Optional.empty(),
                tab -> tab instanceof TerminalTab t ? contextPercent(contextLabels.get(t.sessionId()))
                        : java.util.OptionalDouble.empty(),
                System::currentTimeMillis);
        setRightPanels(settings.getBoolean(SettingsWindow.SHOW_AGENTS, true),
                settings.getBoolean(SettingsWindow.SHOW_LIVE_MAP, false));
        settings.addListener(key -> {
            if (key.startsWith("account.")) {
                javafx.application.Platform.runLater(this::refreshViews);
            }
        });
        tabs.getTabs().addListener((javafx.collections.ListChangeListener<Tab>) c -> {
            while (c.next()) {
                for (var removed : c.getRemoved()) {
                    // A drag reorder removes and re-adds the tab: only a tab that is gone is forgotten.
                    if (removed instanceof TerminalTab t && t.sessionId() != null && !tabs.getTabs().contains(t)) {
                        contextLabels.remove(t.sessionId());
                        liveBoards.remove(t.sessionId());
                        transcripts.remove(t.sessionId());
                        sidebar.forget(t.sessionId());
                    }
                }
            }
            refreshViews();
        });
        tabs.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> refreshViews());
        var statusTimer = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.seconds(3), e -> {
                    refreshViews();
                    usageView.refreshAge(java.time.Instant.now());
                }));
        statusTimer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        statusTimer.play();
        stage.iconifiedProperty().addListener((o, was, iconified) -> {
            if (iconified) {
                statusTimer.pause();
            } else {
                refreshViews();
                statusTimer.play();
            }
        });
        // Quota: once at start for the collapsed line, then only while the usage panel is expanded.
        usageTimer.execute(this::refreshUsage);
        sidebar.usageExpandedProperty().addListener((o, was, expanded) -> setUsagePolling(expanded));
        if (sidebar.usageExpandedProperty().get()) {
            setUsagePolling(true);
        }
        // A click on a tab header or a sidebar row takes the keyboard focus; give it back to the terminal. A click
        // outside the open overview closes it first, or Esc would reach the terminal behind it.
        root.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            if (overview.isOpen() && !(e.getTarget() instanceof javafx.scene.Node n && inside(n, overview))) {
                overview.close();
            }
            if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                tab.focus();
            }
        });

        var scene = new Scene(root, 1200, 800);
        scene.getStylesheets().add(getClass().getResource("/app.css").toExternalForm());
        bindKeys(scene);

        stage.setTitle("FabricManager");
        for (int size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
            stage.getIcons().add(new Image(getClass().getResourceAsStream("/icons/app-" + size + ".png")));
        }
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> {
            if (confirmQuit()) {
                Platform.exit();
            } else {
                e.consume();
            }
        });
        stage.setAlwaysOnTop(settings.getBoolean(ALWAYS_ON_TOP, false));
        stage.show();
        waterReminder = new dev.kamil.fabric.water.WaterReminder(toasts,
                new dev.kamil.fabric.water.WaterStore(dev.kamil.fabric.water.WaterStore.standardDir()));
        waterReminder.start();
        stage.focusedProperty().addListener((o, was, focused) -> {
            if (focused && tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                tab.setUnseen(false);
            }
        });
        tabs.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (stage.isFocused() && now instanceof TerminalTab tab) {
                tab.setUnseen(false);
            }
        });
        try {
            ClaudeEvents.installPlugin(ClaudeEvents.pluginDir());
            watcher = ClaudeEvents.Watcher.start(ClaudeEvents.eventsDir(), this::onEvents);
        } catch (UncheckedIOException e) {
            System.err.println("Session notifications are off: " + e.getMessage());
        }

        var args = getParameters().getRaw();
        var arg = args.isEmpty() ? null : Path.of(args.get(0)).toAbsolutePath();
        if (arg != null && Files.isDirectory(arg)) {
            var tool = recent.lastTool().orElseGet(Tool::defaultTool);
            var account = recent.accountFor(arg);
            Dialogs.logFailure(() -> recent.remember(arg, tool, account));
            open(tool, arg, account);
        }
    }

    @Override
    public void stop() {
        if (sidebar != null) {
            sidebar.stop();
        }
        if (waterReminder != null) {
            waterReminder.stop();
        }
        usageTimer.shutdownNow();
        if (watcher != null) {
            watcher.close();
        }
        tabs.getTabs().clear();
        for (var w : new java.util.ArrayList<>(shellWindows)) {
            w.close();
        }
        // pty reader threads are not daemons
        System.exit(0);
    }

    private void bindKeys(Scene scene) {
        var accelerators = scene.getAccelerators();
        // Each sidebar button and its shortcut run the same action.
        var actions = new java.util.ArrayList<SessionSidebar.Action>();
        // Changes acts on the selected session: disabled while no terminal tab is selected
        var hasSession = javafx.beans.binding.Bindings.createBooleanBinding(
                () -> tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab,
                tabs.getSelectionModel().selectedItemProperty());
        java.util.function.BiConsumer<Shortcut, SessionSidebar.Action> add = (shortcut, action) -> {
            var run = action.run();
            accelerators.put(shortcut.combo(), () -> Platform.runLater(run));
            actions.add(action);
        };
        add.accept(Shortcut.NEW, new SessionSidebar.Action(SessionSidebar.Group.PRIMARY, "+", "New", Shortcut.NEW.tooltip(), this::pick));
        add.accept(Shortcut.SHELL, new SessionSidebar.Action(SessionSidebar.Group.PRIMARY, ">_", "Shell", Shortcut.SHELL.tooltip(),
                () -> {
                    var dir = currentDirectory();
                    openShellWindow(dir, recent.accountFor(dir));
                }));
        add.accept(Shortcut.SETTINGS, new SessionSidebar.Action(SessionSidebar.Group.FOOTER, "⚙", "Settings", Shortcut.SETTINGS.tooltip(),
                () -> openClaudeSettings(currentDirectory(), currentAccount())));
        add.accept(Shortcut.HISTORY, new SessionSidebar.Action(SessionSidebar.Group.GRID, "⎇", "History", Shortcut.HISTORY.tooltip(),
                () -> openHistory(currentDirectory())));
        add.accept(Shortcut.PROCESSES, new SessionSidebar.Action(SessionSidebar.Group.GRID, "▤", "Processes", Shortcut.PROCESSES.tooltip(),
                () -> ProcessesWindow.open(stage, (command, directory) -> {
                    if (command == null) {
                        openShellWindow(directory, recent.accountFor(directory));
                    } else {
                        open(new Tool("command", command), directory, recent.accountFor(directory));
                    }
                })));
        add.accept(Shortcut.QUOTES, new SessionSidebar.Action(SessionSidebar.Group.GRID, "❝", "Quotes", Shortcut.QUOTES.tooltip(),
                () -> dev.kamil.fabric.quotes.QuotesWindow.open(stage, db, quoteBar::refresh)));
        add.accept(Shortcut.AGENTS, new SessionSidebar.Action(SessionSidebar.Group.GRID, "◧", "Agents", Shortcut.AGENTS.tooltip(),
                () -> setRightPanels(!showing(agentsPanel), showing(liveMapPanel))));
        add.accept(Shortcut.LIVE_MAP, new SessionSidebar.Action(SessionSidebar.Group.GRID, "◉", "Live map", Shortcut.LIVE_MAP.tooltip(),
                () -> setRightPanels(showing(agentsPanel), !showing(liveMapPanel))));
        add.accept(Shortcut.OVERVIEW, new SessionSidebar.Action(SessionSidebar.Group.GRID, "▦", "Overview", Shortcut.OVERVIEW.tooltip(),
                () -> overview.toggle()));
        add.accept(Shortcut.SSH, new SessionSidebar.Action(SessionSidebar.Group.GRID, "⇄", "SSH", Shortcut.SSH.tooltip(),
                this::openSsh));
        add.accept(Shortcut.CHANGES, new SessionSidebar.Action(SessionSidebar.Group.GRID, "±", "Changes", Shortcut.CHANGES.tooltip(),
                this::openChanges, hasSession));
        add.accept(Shortcut.WATER, new SessionSidebar.Action(SessionSidebar.Group.GRID, "💧", "Water", Shortcut.WATER.tooltip(),
                () -> dev.kamil.fabric.water.WaterWindow.open(stage)));
        add.accept(Shortcut.SERVERS, new SessionSidebar.Action(SessionSidebar.Group.GRID, "☰", "Servers", Shortcut.SERVERS.tooltip(),
                () -> dev.kamil.fabric.servers.ServersWindow.open(stage)));
        sidebar.setActions(actions);
        // Shortcut only: the session list already does these with a click, double-click or right-click.
        accelerators.put(Shortcut.NEXT_TAB.combo(),
                () -> tabs.getSelectionModel().selectNext());
        accelerators.put(Shortcut.ON_TOP.combo(), () -> {
            boolean on = !stage.isAlwaysOnTop();
            stage.setAlwaysOnTop(on);
            settings.setBoolean(ALWAYS_ON_TOP, on);
            toasts.show("Window", "Always on top: " + (on ? "on" : "off"));
        });
        accelerators.put(Shortcut.COMMANDS.combo(), () -> Platform.runLater(this::openCommands));
        accelerators.put(Shortcut.RENAME.combo(), () -> {
            if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                sidebar.rename(tab);
            }
        });
        accelerators.put(Shortcut.DUPLICATE.combo(), () -> {
            if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                duplicate(tab);
            }
        });
        accelerators.put(Shortcut.CLOSE.combo(), () -> {
            if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
                Platform.runLater(() -> {
                    if (!tab.closeSplitIfFocused()) {
                        tab.requestClose();
                    }
                });
            }
        });
        accelerators.put(Shortcut.PREVIOUS_TAB.combo(), () -> tabs.getSelectionModel().selectPrevious());
        // A filter, not an accelerator: a focused terminal would otherwise take F1 for itself.
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (Shortcut.KEYS.combo().match(e)) {
                KeySheet.toggle(stage);
                e.consume();
            }
        });
    }

    /** Lists the code blocks of the selected session's last answer; the transcript is read off the FX thread. */
    private void openCommands() {
        if (!(tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab)) {
            return;
        }
        var sessionId = tab.sessionId();
        var directory = tab.directory();
        Thread.ofPlatform().daemon().name("commands-transcript").start(() -> {
            var blocks = SessionTranscripts.find(ClaudeEvents.eventsDir(), sessionId, directory)
                    .map(CodeBlocks::lastAnswer).orElse(java.util.List.of());
            Platform.runLater(() -> {
                if (blocks.isEmpty()) {
                    toasts.show("Commands", "No code block in the last answer");
                    return;
                }
                new CommandPicker(stage, blocks, tab::runInShell, code -> Clip.show(code, toasts)).show();
            });
        });
    }

    private void openChanges() {
        if (tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab) {
            ChangesWindow.open(stage, tab.directory());
        }
    }

    private void openSsh() {
        new SshPicker(stage, SshConfig.standard(), sshHosts, entry -> open(
                entry.fromApp()
                        ? Tool.ssh(entry.app().name(), entry.app().hostName(), entry.app().user(),
                                entry.app().port(), entry.app().identity())
                        : Tool.ssh(entry.alias()),
                Path.of(System.getProperty("user.home")), currentAccount())).show();
    }

    private java.util.concurrent.ScheduledFuture<?> usagePolling;

    /** Fetches now and every 120 s while on; cancels when off. FX thread only. */
    private void setUsagePolling(boolean on) {
        if (usagePolling != null) {
            usagePolling.cancel(false);
            usagePolling = null;
        }
        if (on) {
            usagePolling = usageTimer.scheduleWithFixedDelay(
                    this::refreshUsage, 0, 120, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private void refreshUsage() {
        try {
            var quota = quotaClient.fetch();
            Platform.runLater(() -> usageView.update(quota, java.time.ZoneId.systemDefault(), java.time.Instant.now()));
        } catch (RuntimeException e) {
            Diagnostics.warnOnce("Usage refresh failed: " + e);
        }
    }

    /** Context usage of one session, read off the FX thread. */
    private void refreshContext(String sessionId, Path directory) {
        usageTimer.execute(() -> {
            try {
                SessionTranscripts.find(ClaudeEvents.eventsDir(), sessionId, directory).ifPresent(path -> {
                    var usage = transcripts.computeIfAbsent(sessionId, id -> new TranscriptUsage(path));
                    try {
                        usage.refresh();
                    } catch (java.io.IOException e) {
                        Diagnostics.warnOnce("Cannot read the transcript " + path + ": " + e.getMessage());
                        return;
                    }
                    var text = UsageView.contextLabel(usage.contextTokens(), usage.window());
                    var title = usage.title();
                    contextLabels.put(sessionId, text);
                    Platform.runLater(() -> {
                        sidebar.setContext(sessionId, text, title);
                        refreshViews();
                    });
                });
            } catch (RuntimeException e) {
                Diagnostics.warnOnce("Context refresh failed: " + e);
            }
        });
    }

    /** Applies the last state change of the batch. */
    private void onEvents(String sessionId, java.util.List<ClaudeEvents.Event> events) {
        // Status events arrive on every tool call; a feed batch alone needs no second transcript refresh.
        if (events.stream().anyMatch(e -> !(e instanceof ClaudeEvents.FeedBatch))) {
            for (var t : tabs.getTabs()) {
                if (t instanceof TerminalTab tab && tab.sessionId().equals(sessionId)) {
                    refreshContext(sessionId, tab.directory());
                    break;
                }
            }
        }
        TerminalTab.Activity last = null;
        for (var event : events) {
            if (event instanceof ClaudeEvents.FeedBatch feed) {
                onFeed(feed);
            }
            if (event instanceof ClaudeEvents.ActivityChanged changed) {
                last = changed.activity();
            }
        }
        if (last != null) {
            var status = last.name();
            Dialogs.logFailure(() -> store.status(sessionId, status));
            onActivity(sessionId, last);
        }
    }

    private void onActivity(String sessionId, TerminalTab.Activity activity) {
        for (var t : tabs.getTabs()) {
            if (t instanceof TerminalTab tab && tab.sessionId().equals(sessionId)) {
                tab.setActivity(activity);
                sidebar.refresh();
                refreshViews();
                if (activity == TerminalTab.Activity.WORKING) {
                    return;
                }
                if (!(tab.isSelected() && stage.isFocused())) {
                    tab.setUnseen(true);
                    sidebar.refresh();
                    refreshViews();
                }
                notifier.onState(sessionId, tab.name().isBlank() ? tab.directory().getFileName() == null ? "/"
                        : tab.directory().getFileName().toString() : tab.name(), activity, stage.isFocused(),
                        tab.isSelected());
                return;
            }
        }
    }

    /**
     * Feeds a session's parsed hook events to its live board (FX thread), then redraws the live map when it shows
     * the selected tab. A session without an open tab gets no board.
     */
    private void onFeed(ClaudeEvents.FeedBatch feed) {
        TerminalTab owner = null;
        for (var t : tabs.getTabs()) {
            if (t instanceof TerminalTab tab && tab.sessionId().equals(feed.session())) {
                owner = tab;
                break;
            }
        }
        if (owner == null) {
            return;
        }
        liveBoards.accept(feed.session(), feed.events(), feed.at());
        if (showing(liveMapPanel) && owner.isSelected()) {
            liveMapPanel.refresh();
        }
    }

    /** The percent of a context label such as "ctx 50k / 200k · 25%"; empty without one. */
    static java.util.OptionalDouble contextPercent(String label) {
        if (label != null) {
            var m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)%\\s*$").matcher(label.trim());
            if (m.find()) {
                return java.util.OptionalDouble.of(Double.parseDouble(m.group(1)));
            }
        }
        return java.util.OptionalDouble.empty();
    }

    private boolean showing(javafx.scene.Node panel) {
        var right = root.getRight();
        return right == panel || right instanceof javafx.scene.layout.VBox box && box.getChildren().contains(panel);
    }

    /** The right slot: the agents panel, the live map, both in a VBox, or nothing. */
    private void setRightPanels(boolean agents, boolean liveMap) {
        root.setRight(null);
        if (agents && liveMap) {
            // The map takes the height the agents list leaves; both are as wide as the wider one.
            javafx.scene.layout.VBox.setVgrow(liveMapPanel, javafx.scene.layout.Priority.ALWAYS);
            root.setRight(new javafx.scene.layout.VBox(agentsPanel, liveMapPanel));
        } else if (agents) {
            root.setRight(agentsPanel);
        } else if (liveMap) {
            root.setRight(liveMapPanel);
        }
        if (liveMap) {
            liveMapPanel.refresh();
        }
    }

    /** Redraws the agents panel and the status line (FX thread). */
    private void refreshViews() {
        agentsPanel.refresh();
        statusText.setText(tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab
                ? AgentsPanel.statusLine(tab, contextLabels.get(tab.sessionId())) : "");
    }

    private Path currentDirectory() {
        return tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab
                ? tab.directory() : lastDirectory;
    }

    private Account currentAccount() {
        return tabs.getSelectionModel().getSelectedItem() instanceof TerminalTab tab
                ? tab.account() : Account.personal(Path.of(System.getProperty("user.home")));
    }

    private void openHistory(Path directory) {
        Thread.ofPlatform().daemon().name("history-git").start(() -> {
            var found = GitRepo.of(directory);
            var branch = found.isPresent() ? GitBranch.of(directory).orElse("detached") : "";
            Platform.runLater(() -> found.ifPresentOrElse(
                    repo -> HistoryWindow.open(stage, repo, branch,
                            dir -> open(Tool.defaultTool(), dir, recent.accountFor(dir))),
                    () -> Dialogs.error(stage, "No git repository", directory + " is not inside a git repository.")));
        });
    }

    private void openClaudeSettings(Path directory, Account account) {
        SettingsWindow.open(stage, settings, directory, account);
    }

    private void pick() {
        var openIds = new java.util.HashSet<String>();
        for (var t : tabs.getTabs()) {
            if (t instanceof TerminalTab tab) {
                openIds.add(tab.sessionId());
            }
        }
        new ProjectPicker(stage, recent, store, openIds).showAndWait().ifPresent(choice -> {
            if (choice.resume() != null) {
                var saved = choice.resume();
                Dialogs.attempt(stage, "Cannot save the recent project",
                        () -> recent.remember(saved.project(), saved.tool(), saved.account()));
                show(() -> TerminalTab.resume(saved, lifecycle), saved.tool(), saved.project());
                return;
            }
            Dialogs.attempt(stage, "Cannot save the recent project",
                    () -> recent.remember(choice.directory(), choice.tool(), choice.account()));
            if (choice.tool().isShell()) {
                openShellWindow(choice.directory(), choice.account());
            } else {
                open(choice.tool(), choice.directory(), choice.account());
            }
        });
    }

    /** Opens a plain shell in its own window. */
    void openShellWindow(Path directory, Account account) {
        TerminalTab tab;
        try {
            tab = TerminalTab.open(Tool.SHELL, directory, account, lifecycle);
        } catch (UncheckedIOException e) {
            Dialogs.error(stage, "Cannot start " + Tool.SHELL.name(), e.getMessage() + "\n" + e.getCause().getMessage());
            return;
        }
        lastDirectory = directory;
        var window = new dev.kamil.fabric.terminal.TerminalWindow(stage, tab);
        shellWindows.add(window);
        window.onHidden(() -> shellWindows.remove(window));
        window.show();
    }

    java.util.List<dev.kamil.fabric.terminal.TerminalWindow> shellWindows() {
        return shellWindows;
    }

    private void open(Tool tool, Path directory, Account account) {
        show(() -> TerminalTab.open(tool, directory, account, lifecycle), tool, directory);
    }

    /** Exports the transcript of {@code a} to markdown and asks {@code b} to read it. */
    private void fuse(TerminalTab a, TerminalTab b) {
        Dialogs.attempt(stage, "Fuse failed", () -> {
            var aTitle = a.displayName();
            var transcript = SessionTranscripts.find(ClaudeEvents.eventsDir(), a.sessionId(), a.directory());
            if (transcript.isEmpty()) {
                Dialogs.error(stage, "No transcript", "Session \"" + aTitle + "\" has no transcript yet.");
                return;
            }
            try {
                var md = TranscriptMarkdown.export(transcript.get(), TranscriptMarkdown.defaultDir(), aTitle,
                        a.directory());
                // No '@' in the prompt: the file autocomplete popup would swallow Enter.
                b.send("Read the file " + md + " - it is the transcript of another session (\"" + aTitle
                        + "\"). Continue with that context too.\n");
                tabs.getSelectionModel().select(b);
                if (Dialogs.confirm(stage, "Close \"" + aTitle + "\"?",
                        "\"" + b.displayName() + "\" now has its context.", "Close")) {
                    a.requestClose();
                }
            } catch (java.io.IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Opens a new tab with the tool, folder and account of {@code tab}. */
    private void duplicate(TerminalTab tab) {
        show(tab::duplicate, tab.tool(), tab.directory());
    }

    private void show(java.util.function.Supplier<TerminalTab> create, Tool tool, Path directory) {
        TerminalTab tab;
        try {
            tab = create.get();
        } catch (UncheckedIOException e) {
            Dialogs.error(stage, "Cannot start " + tool.name(), e.getMessage() + "\n" + e.getCause().getMessage());
            return;
        }
        lastDirectory = directory;
        tab.setPinned(store.isPinned(tab.sessionId()));
        tabs.getTabs().add(tab);
        tabs.getSelectionModel().select(tab);
        tab.focus();
    }

    /** Asks before quitting while a tool still runs in any tab. */
    private boolean confirmQuit() {
        long running = tabs.getTabs().stream()
                .filter(t -> t instanceof TerminalTab tab && tab.busy())
                .count() + shellWindows.stream().filter(dev.kamil.fabric.terminal.TerminalWindow::busy).count();
        if (running == 0) {
            return true;
        }
        var sessions = running == 1 ? "1 session is" : running + " sessions are";
        return Dialogs.confirm(stage, "Quit FabricManager?", sessions + " still running. Quitting ends them.", "Quit");
    }

    private static boolean inside(javafx.scene.Node node, javafx.scene.Node ancestor) {
        for (var n = node; n != null; n = n.getParent()) {
            if (n == ancestor) {
                return true;
            }
        }
        return false;
    }
}
