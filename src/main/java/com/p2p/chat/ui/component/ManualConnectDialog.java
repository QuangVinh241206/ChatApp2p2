package com.p2p.chat.ui.component;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.service.P2pNodeService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Modal dialog allowing the user to manually connect to a peer via IP/Host and Control Port.
 */
public final class ManualConnectDialog extends Dialog<PeerInfo> {

    private final TextField hostField = new TextField();
    private final TextField portField = new TextField("9001");
    private final Label errorLabel = new Label();
    private final ProgressIndicator spinner = new ProgressIndicator();
    private final HBox statusRow = new HBox(8);

    public ManualConnectDialog(Window owner, P2pNodeService nodeService, Consumer<PeerInfo> onConnected) {
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Connect Manually to Peer");
        setHeaderText(null);

        ButtonType connectBtnType = new ButtonType("Connect", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(connectBtnType, ButtonType.CANCEL);

        VBox content = new VBox(14);
        content.setPadding(new Insets(18, 20, 10, 20));
        content.setPrefWidth(390);

        HBox titleRow = new HBox(10);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(Feather.LINK_2);
        icon.setIconSize(18);
        Label title = new Label("Direct P2P Connection");
        title.getStyleClass().add("chat-title");
        titleRow.getChildren().addAll(icon, title);

        Label subtitle = new Label("Enter the remote peer's LAN IP address (or 127.0.0.1 for local test) and TCP control port.");
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);

        GridPane form = new GridPane();
        form.setHgap(12);
        form.setVgap(10);

        Label hostLbl = new Label("Host / IP");
        hostLbl.getStyleClass().add("primary-text");
        hostField.setPromptText("e.g. 192.168.1.42 or 127.0.0.1");
        hostField.setText("127.0.0.1");
        GridPane.setHgrow(hostField, Priority.ALWAYS);

        Label portLbl = new Label("Control Port");
        portLbl.getStyleClass().add("primary-text");
        portField.setPromptText("9001");
        GridPane.setHgrow(portField, Priority.ALWAYS);

        form.add(hostLbl, 0, 0);
        form.add(hostField, 1, 0);
        form.add(portLbl, 0, 1);
        form.add(portField, 1, 1);

        spinner.setPrefSize(18, 18);
        spinner.setVisible(false);
        spinner.setManaged(false);

        errorLabel.setWrapText(true);
        errorLabel.setStyle("-fx-text-fill: #EF4444; -fx-font-size: 12px;");
        errorLabel.setVisible(false);
        errorLabel.setManaged(false);

        statusRow.setAlignment(Pos.CENTER_LEFT);
        statusRow.getChildren().addAll(spinner, errorLabel);

        content.getChildren().addAll(titleRow, subtitle, form, statusRow);
        getDialogPane().setContent(content);

        Button connectButton = (Button) getDialogPane().lookupButton(connectBtnType);
        connectButton.getStyleClass().add("primary-button");

        // Intercept Connect click to validate and run async connection before closing
        connectButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            attemptConnect(nodeService, connectButton, onConnected);
        });

        setResultConverter(buttonType -> null);
        Platform.runLater(hostField::requestFocus);
    }

    private void attemptConnect(P2pNodeService nodeService, Button connectButton, Consumer<PeerInfo> onConnected) {
        String host = hostField.getText() == null ? "" : hostField.getText().trim();
        String portText = portField.getText() == null ? "" : portField.getText().trim();

        if (host.isEmpty()) {
            showError("Host / IP address cannot be empty.");
            hostField.requestFocus();
            return;
        }

        int port;
        try {
            port = Integer.parseInt(portText);
            if (port < 1 || port > 65535) {
                showError("Port must be between 1 and 65535.");
                portField.requestFocus();
                return;
            }
        } catch (NumberFormatException ex) {
            showError("Control Port must be a valid integer.");
            portField.requestFocus();
            return;
        }

        setBusy(true, connectButton);
        nodeService.connectManually(host, port).whenComplete((peer, err) -> Platform.runLater(() -> {
            setBusy(false, connectButton);
            if (err != null) {
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                showError("Connection failed: " + (cause.getMessage() != null ? cause.getMessage() : "Unreachable peer"));
            } else if (peer != null) {
                if (onConnected != null) {
                    onConnected.accept(peer);
                }
                setResult(peer);
                close();
            }
        }));
    }

    private void setBusy(boolean busy, Button connectButton) {
        connectButton.setDisable(busy);
        hostField.setDisable(busy);
        portField.setDisable(busy);
        spinner.setVisible(busy);
        spinner.setManaged(busy);
        if (busy) {
            errorLabel.setVisible(false);
            errorLabel.setManaged(false);
        }
    }

    private void showError(String message) {
        errorLabel.setText(message);
        errorLabel.setVisible(true);
        errorLabel.setManaged(true);
    }

    public static Optional<PeerInfo> showAndConnect(Window owner, P2pNodeService nodeService, Consumer<PeerInfo> onConnected) {
        ManualConnectDialog dialog = new ManualConnectDialog(owner, nodeService, onConnected);
        return dialog.showAndWait();
    }
}

