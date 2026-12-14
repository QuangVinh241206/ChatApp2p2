package com.p2p.chat.ui.component;

import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.service.GroupService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Modal dialogs for creating a P2P group from discovered peers
 * and managing existing group members (invite / leave).
 */
public final class GroupDialog {

    private GroupDialog() {
    }

    public static void showCreateGroup(
            Window owner,
            List<PeerInfo> availablePeers,
            GroupService groupService,
            Consumer<GroupRoom> onCreated
    ) {
        Dialog<GroupRoom> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Create P2P Group");
        dialog.setHeaderText(null);

        ButtonType createBtnType = new ButtonType("Create Group", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(createBtnType, ButtonType.CANCEL);

        VBox content = new VBox(12);
        content.setPadding(new Insets(18, 20, 10, 20));
        content.setPrefWidth(420);

        HBox titleRow = new HBox(10);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(Feather.USERS);
        icon.setIconSize(18);
        Label title = new Label("New P2P Collaboration Group");
        title.getStyleClass().add("chat-title");
        titleRow.getChildren().addAll(icon, title);

        TextField nameField = new TextField();
        nameField.setPromptText("Group name (e.g. Project Alpha)");

        Label membersLbl = new Label("Select Peers to Invite:");
        membersLbl.getStyleClass().add("section-header");

        ListView<CheckBox> peerChecklist = new ListView<>();
        peerChecklist.setPrefHeight(170);
        peerChecklist.getStyleClass().add("sidebar-list");
        Map<CheckBox, String> peerIdMap = new HashMap<>();

        for (PeerInfo peer : availablePeers) {
            CheckBox cb = new CheckBox(peer.displayName() + " (" + peer.ipAddress() + ")");
            peerIdMap.put(cb, peer.peerId());
            peerChecklist.getItems().add(cb);
        }
        if (availablePeers.isEmpty()) {
            peerChecklist.setPlaceholder(new Label("No peers online yet — you can still create and invite later."));
        }

        Label errorLbl = new Label();
        errorLbl.setStyle("-fx-text-fill: #EF4444; -fx-font-size: 12px;");
        errorLbl.setVisible(false);
        errorLbl.setManaged(false);

        content.getChildren().addAll(titleRow, nameField, membersLbl, peerChecklist, errorLbl);
        dialog.getDialogPane().setContent(content);

        Button createBtn = (Button) dialog.getDialogPane().lookupButton(createBtnType);
        createBtn.getStyleClass().add("primary-button");
        createBtn.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            String name = nameField.getText() == null ? "" : nameField.getText().trim();
            if (name.isEmpty()) {
                errorLbl.setText("Group name cannot be empty.");
                errorLbl.setVisible(true);
                errorLbl.setManaged(true);
                nameField.requestFocus();
                return;
            }
            List<String> selectedIds = new ArrayList<>();
            for (var entry : peerIdMap.entrySet()) {
                if (entry.getKey().isSelected()) {
                    selectedIds.add(entry.getValue());
                }
            }
            createBtn.setDisable(true);
            groupService.createGroup(name, selectedIds).whenComplete((room, err) -> Platform.runLater(() -> {
                createBtn.setDisable(false);
                if (err != null) {
                    errorLbl.setText("Failed to create group: " + err.getMessage());
                    errorLbl.setVisible(true);
                    errorLbl.setManaged(true);
                } else if (room != null) {
                    if (onCreated != null) {
                        onCreated.accept(room);
                    }
                    dialog.setResult(room);
                    dialog.close();
                }
            }));
        });

        Platform.runLater(nameField::requestFocus);
        dialog.showAndWait();
    }

    public static void showManageGroup(
            Window owner,
            GroupRoom group,
            List<PeerInfo> availablePeers,
            GroupService groupService,
            Consumer<GroupRoom> onUpdated,
            Consumer<String> onLeft
    ) {
        Dialog<Void> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("Group — " + group.name());
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        VBox content = new VBox(12);
        content.setPadding(new Insets(18, 20, 10, 20));
        content.setPrefWidth(430);

        HBox titleRow = new HBox(10);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(Feather.USERS);
        icon.setIconSize(18);
        Label title = new Label(group.name());
        title.getStyleClass().add("chat-title");
        HBox.setHgrow(title, Priority.ALWAYS);

        Button leaveBtn = new Button("Leave Group");
        leaveBtn.setGraphic(new FontIcon(Feather.LOG_OUT));
        leaveBtn.getStyleClass().add("secondary-button");
        leaveBtn.setOnAction(e -> {
            leaveBtn.setDisable(true);
            groupService.leaveGroup(group.groupId()).whenComplete((v, err) -> Platform.runLater(() -> {
                if (err == null) {
                    if (onLeft != null) {
                        onLeft.accept(group.groupId());
                    }
                    dialog.close();
                } else {
                    leaveBtn.setDisable(false);
                }
            }));
        });
        titleRow.getChildren().addAll(icon, title, leaveBtn);

        Label membersLbl = new Label("Current Members (" + group.memberPeerIds().size() + ")");
        membersLbl.getStyleClass().add("section-header");

        ListView<String> membersList = new ListView<>();
        membersList.setPrefHeight(100);
        membersList.getStyleClass().add("sidebar-list");
        Map<String, String> nameLookup = new HashMap<>();
        for (PeerInfo p : availablePeers) {
            nameLookup.put(p.peerId(), p.displayName() + " (" + p.ipAddress() + ")");
        }
        for (String id : group.memberPeerIds()) {
            membersList.getItems().add(nameLookup.getOrDefault(id, id));
        }

        Label inviteLbl = new Label("Invite Additional Peers");
        inviteLbl.getStyleClass().add("section-header");

        Set<String> existingSet = new HashSet<>(group.memberPeerIds());
        ListView<CheckBox> inviteList = new ListView<>();
        inviteList.setPrefHeight(110);
        inviteList.getStyleClass().add("sidebar-list");
        Map<CheckBox, String> inviteMap = new HashMap<>();
        for (PeerInfo p : availablePeers) {
            if (!existingSet.contains(p.peerId())) {
                CheckBox cb = new CheckBox(p.displayName() + " (" + p.ipAddress() + ")");
                inviteMap.put(cb, p.peerId());
                inviteList.getItems().add(cb);
            }
        }
        if (inviteList.getItems().isEmpty()) {
            inviteList.setPlaceholder(new Label("All discovered peers are already in this group."));
        }

        Button inviteBtn = new Button("Invite Selected");
        inviteBtn.setGraphic(new FontIcon(Feather.USER_PLUS));
        inviteBtn.getStyleClass().add("primary-button");
        inviteBtn.setDisable(inviteList.getItems().isEmpty());
        inviteBtn.setOnAction(e -> {
            List<String> toInvite = new ArrayList<>();
            for (var entry : inviteMap.entrySet()) {
                if (entry.getKey().isSelected()) {
                    toInvite.add(entry.getValue());
                }
            }
            if (toInvite.isEmpty()) {
                return;
            }
            inviteBtn.setDisable(true);
            groupService.invitePeers(group.groupId(), toInvite).whenComplete((updated, err) -> Platform.runLater(() -> {
                if (err == null && updated != null) {
                    if (onUpdated != null) {
                        onUpdated.accept(updated);
                    }
                    dialog.close();
                } else {
                    inviteBtn.setDisable(false);
                }
            }));
        });

        content.getChildren().addAll(titleRow, membersLbl, membersList, inviteLbl, inviteList, inviteBtn);
        dialog.getDialogPane().setContent(content);
        dialog.showAndWait();
    }
}

