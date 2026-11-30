package dev.kamil.fabric.terminal;

import dev.kamil.fabric.Clip;
import dev.kamil.fabric.Dialogs;
import dev.kamil.fabric.claude.usage.CodeBlocks.CodeBlock;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;

/** Popup that lists the code blocks of Claude's last answer: Enter runs one in the shell, C copies it. */
public final class CommandPicker {

    private static final String RUN_HINT = "Enter run in shell · C copy · Esc close";
    private static final String COPY_HINT = "Enter copy (not a shell command) · C copy · Esc close";

    private final Stage stage = new Stage(StageStyle.UNDECORATED);
    private final Consumer<String> onRun;
    private final Consumer<String> onCopied;
    private final ListView<CodeBlock> list = new ListView<>();
    private final TextArea preview = new TextArea();
    private final Label hint = Dialogs.keyHint(RUN_HINT);

    public CommandPicker(Window owner, List<CodeBlock> blocks, Consumer<String> onRun, Consumer<String> onCopied) {
        this.onRun = onRun;
        this.onCopied = onCopied;
        stage.initOwner(owner);

        list.getItems().setAll(blocks);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(CodeBlock item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : rowText(item));
            }
        });
        list.setPrefHeight(180);
        preview.setEditable(false);
        preview.setPrefRowCount(8);
        preview.setStyle("-fx-font-family: monospace;");
        preview.setFocusTraversable(false);
        VBox.setVgrow(preview, Priority.ALWAYS);
        list.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            preview.setText(now == null ? "" : now.code());
            hint.setText(now != null && !now.runnable() ? COPY_HINT : RUN_HINT);
        });

        var root = new VBox(8, list, preview, hint);
        root.getStyleClass().add("picker-picker");
        root.setPadding(new Insets(10));
        root.setPrefSize(600, 400);
        var scene = new Scene(root);
        scene.getStylesheets().add(Dialogs.class.getResource("/app.css").toExternalForm());
        scene.getStylesheets().add(CommandPicker.class.getResource("/picker.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onKey);
        Dialogs.closeOnEscape(scene, stage);
        stage.setScene(scene);
    }

    /** First line, plus "(N lines)" when the block is longer. */
    static String rowText(CodeBlock block) {
        var lines = block.code().strip().split("\n", -1);
        return lines.length > 1 ? lines[0] + "  (" + lines.length + " lines)" : lines[0];
    }

    /** Shows the popup centred on the owner window, first row selected, list focused. */
    public void show() {
        var owner = stage.getOwner();
        stage.setOnShown(e -> {
            stage.setX(owner.getX() + (owner.getWidth() - stage.getWidth()) / 2);
            stage.setY(owner.getY() + (owner.getHeight() - stage.getHeight()) / 3);
            list.requestFocus();
        });
        if (!list.getItems().isEmpty()) {
            list.getSelectionModel().select(0);
        }
        stage.show();
    }

    Stage stage() {
        return stage;
    }

    private void onKey(KeyEvent e) {
        var block = list.getSelectionModel().getSelectedItem();
        if (block == null) {
            return;
        }
        if (e.getCode() == KeyCode.ENTER) {
            e.consume();
            if (block.runnable()) {
                stage.close();
                onRun.accept(block.code());
            } else {
                copy(block);
            }
        } else if (e.getCode() == KeyCode.C && !e.isAltDown() && !e.isMetaDown()) {
            e.consume();
            copy(block);
        }
    }

    private void copy(CodeBlock block) {
        if (!Clip.write(block.code())) {
            hint.setText("Copy failed: could not write to the clipboard");
            return;
        }
        stage.close();
        onCopied.accept(block.code());
    }
}
