package com.p2p.chat;

import atlantafx.base.theme.PrimerDark;
import com.p2p.chat.ui.controller.MainController;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.io.IOException;
import java.util.Objects;

/**
 * JavaFX Application entry class. Configures AtlantaFX modern theme and boots the main window.
 */
public class App extends Application {

    private ServiceRegistry services;
    private MainController controller;

    @Override
    public void start(Stage primaryStage) throws IOException {
        Application.setUserAgentStylesheet(new PrimerDark().getUserAgentStylesheet());

        services = new ServiceRegistry();

        FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                App.class.getResource("/fxml/MainWindow.fxml"),
                "Missing /fxml/MainWindow.fxml"
        ));
        Parent root = loader.load();

        controller = loader.getController();
        controller.initServices(services);

        Scene scene = new Scene(root, 1280, 800);
        scene.getStylesheets().add(Objects.requireNonNull(
                App.class.getResource("/css/styles.css"),
                "Missing /css/styles.css"
        ).toExternalForm());

        primaryStage.setTitle("ChatApp2p2 — Pure P2P File Sharing & Collaboration");
        primaryStage.setMinWidth(980);
        primaryStage.setMinHeight(640);
        primaryStage.setScene(scene);
        primaryStage.show();

        services.startAll();
    }

    @Override
    public void stop() {
        if (controller != null) {
            controller.shutdown();
        }
        if (services != null) {
            services.shutdownAll();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
