package com.p2p.chat.ui.component;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.ui.theme.ThemeManager;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Settings panel for Display Name, Download Directory, MongoDB URI,
 * and AtlantaFX Dark/Light theme switching, persisting overrides to application-local.properties.
 */
public final class SettingsPane extends VBox {

    private static final Logger log = LoggerFactory.getLogger(SettingsPane.class);

    private final TextField displayNameField = new TextField();
    private final TextField downloadDirField = new TextField();
    private final TextField mongoUriField = new TextField();
    private final TextField mongoDbField = new TextField();
    private final ComboBox<ThemeManager.ThemeMode> themeCombo = new ComboBox<>();
    private final Label statusLabel = new Label();

    private ThemeManager themeManager;

    public SettingsPane() {
        setSpacing(16);
        setPadding(new Insets(22));
        VBox.setVgrow(this, Priority.ALWAYS);

        VBox card = new VBox(16);
        card.setMaxWidth(640);
        card.getStyleClass().add("card-panel");

        HBox header = new HBox(10);
        header.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(Feather.SETTINGS);
        icon.setIconSize(18);
        Label title = new Label("Node & Application Settings");
        title.getStyleClass().add("chat-title");
        header.getChildren().addAll(icon, title);

        GridPane form = new GridPane();
        form.setHgap(14);
        form.setVgap(12);

        Label nameLbl = new Label("Display Name");
        nameLbl.getStyleClass().add("primary-text");
        displayNameField.setPromptText("Peer Display Name");
        GridPane.setHgrow(displayNameField, Priority.ALWAYS);

        Label dirLbl = new Label("Download Directory");
        dirLbl.getStyleClass().add("primary-text");
        Button browseBtn = new Button("Browse");
        browseBtn.setGraphic(new FontIcon(Feather.FOLDER));
        browseBtn.getStyleClass().add("secondary-button");
        browseBtn.setOnAction(e -> browseDirectory());
        HBox dirRow = new HBox(8, downloadDirField, browseBtn);
        HBox.setHgrow(downloadDirField, Priority.ALWAYS);
        GridPane.setHgrow(dirRow, Priority.ALWAYS);

        Label mongoUriLbl = new Label("MongoDB URI");
        mongoUriLbl.getStyleClass().add("primary-text");
        mongoUriField.setPromptText("mongodb://localhost:27017");
        GridPane.setHgrow(mongoUriField, Priority.ALWAYS);

        Label mongoDbLbl = new Label("MongoDB Database");
        mongoDbLbl.getStyleClass().add("primary-text");
        mongoDbField.setPromptText("chatapp_p2p");
        GridPane.setHgrow(mongoDbField, Priority.ALWAYS);

        Label themeLbl = new Label("Appearance Theme");
        themeLbl.getStyleClass().add("primary-text");
        themeCombo.getItems().addAll(ThemeManager.ThemeMode.DARK, ThemeManager.ThemeMode.LIGHT);
        themeCombo.setOnAction(e -> {
            if (themeManager != null && themeCombo.getValue() != null) {
                themeManager.applyTheme(themeCombo.getValue());
            }
        });

        form.add(nameLbl, 0, 0);
        form.add(displayNameField, 1, 0);
        form.add(dirLbl, 0, 1);
        form.add(dirRow, 1, 1);
        form.add(mongoUriLbl, 0, 2);
        form.add(mongoUriField, 1, 2);
        form.add(mongoDbLbl, 0, 3);
        form.add(mongoDbField, 1, 3);
        form.add(themeLbl, 0, 4);
        form.add(themeCombo, 1, 4);

        HBox footer = new HBox(12);
        footer.setAlignment(Pos.CENTER_LEFT);
        Button saveBtn = new Button("Save Settings");
        saveBtn.setGraphic(new FontIcon(Feather.SAVE));
        saveBtn.getStyleClass().add("primary-button");
        saveBtn.setOnAction(e -> saveLocalProperties());

        statusLabel.getStyleClass().add("muted-text");
        footer.getChildren().addAll(saveBtn, statusLabel);

        card.getChildren().addAll(header, form, footer);
        getChildren().add(card);
    }

    public void bind(AppConfig config, ThemeManager themeManager) {
        this.themeManager = themeManager;
        if (config != null) {
            displayNameField.setText(config.getDisplayName());
            downloadDirField.setText(config.getDownloadDir().toString());
            mongoUriField.setText(config.getMongoUri());
            mongoDbField.setText(config.getMongoDatabase());
        }
        if (themeManager != null) {
            themeCombo.setValue(themeManager.getCurrentMode());
        }
    }

    public void syncThemeSelection(ThemeManager.ThemeMode mode) {
        if (mode != null) {
            themeCombo.setValue(mode);
        }
    }

    private void browseDirectory() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Select Default Download Directory");
        if (getScene() != null && getScene().getWindow() != null) {
            File dir = chooser.showDialog(getScene().getWindow());
            if (dir != null) {
                downloadDirField.setText(dir.getAbsolutePath());
            }
        }
    }

    private void saveLocalProperties() {
        Properties props = new Properties();
        props.setProperty("p2p.display.name", displayNameField.getText().trim());
        props.setProperty("transfer.download.dir", downloadDirField.getText().trim());
        props.setProperty("mongodb.uri", mongoUriField.getText().trim());
        props.setProperty("mongodb.database", mongoDbField.getText().trim());

        Path target = Path.of("application-local.properties");
        try (OutputStream os = Files.newOutputStream(target)) {
            props.store(os, "ChatApp2p2 Local User Preferences");
            statusLabel.setText("Saved to application-local.properties (restart node to apply network/DB changes).");
            statusLabel.setStyle("-fx-text-fill: #22C55E;");
            log.info("Saved local settings override to {}", target.toAbsolutePath());
        } catch (Exception ex) {
            statusLabel.setText("Failed to save settings: " + ex.getMessage());
            statusLabel.setStyle("-fx-text-fill: #EF4444;");
            log.warn("Failed to save application-local.properties: {}", ex.getMessage());
        }
    }
}

