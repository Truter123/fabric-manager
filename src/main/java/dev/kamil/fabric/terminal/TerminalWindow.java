package dev.kamil.fabric.terminal;

import javafx.scene.Scene;
import javafx.scene.control.TabPane;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import javafx.stage.Window;

/** A plain shell in its own window instead of a tab of the main window. */
public final class TerminalWindow {

    private final Stage stage = new Stage();
    private final TerminalTab tab;
    private final TabPane pane = new TabPane();

    public TerminalWindow(Window owner, TerminalTab tab) {
        this.tab = tab;
        pane.getTabs().add(tab);
        pane.getStyleClass().add("single-tab");
        stage.initOwner(owner);
        var name = tab.directory().getFileName();
        stage.setTitle("Shell — " + (name == null ? tab.directory().toString() : name.toString()));
        for (int size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
            stage.getIcons().add(new Image(getClass().getResourceAsStream("/icons/app-" + size + ".png")));
        }
        var scene = new Scene(pane, 900, 600);
        scene.getStylesheets().add(getClass().getResource("/app.css").toExternalForm());
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> {
            if (!tab.confirmClose()) {
                e.consume();
            }
        });
        stage.setOnHidden(e -> tab.release());
        // The shell ended (exit): nothing is left to show.
        pane.getTabs().addListener((javafx.collections.ListChangeListener<javafx.scene.control.Tab>) c -> {
            if (pane.getTabs().isEmpty()) {
                stage.hide();
            }
        });
    }

    public void show() {
        stage.show();
        stage.toFront();
        tab.focus();
    }

    public Stage stage() {
        return stage;
    }

    public TerminalTab tab() {
        return tab;
    }

    public boolean busy() {
        return tab.busy();
    }

    /** Hides the window; the tab is released by the hidden handler (and here, when it never showed). */
    public void close() {
        stage.hide();
        tab.release();
    }

    /** Registers {@code onHidden} to run after the window is hidden, e.g. to drop it from a list. */
    public void onHidden(Runnable onHidden) {
        var previous = stage.getOnHidden();
        stage.setOnHidden(e -> {
            if (previous != null) {
                previous.handle(e);
            }
            onHidden.run();
        });
    }
}
