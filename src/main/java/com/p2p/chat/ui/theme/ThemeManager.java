package com.p2p.chat.ui.theme;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.scene.Parent;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Centralized theme manager switching between AtlantaFX PrimerDark and PrimerLight
 * and synchronizing root CSS theme classes.
 */
public final class ThemeManager {

    public enum ThemeMode {
        DARK,
        LIGHT
    }

    private static final String CLASS_DARK = "theme-dark";
    private static final String CLASS_LIGHT = "theme-light";

    private ThemeMode currentMode = ThemeMode.DARK;
    private Parent rootNode;
    private Consumer<ThemeMode> onThemeChanged;

    public void attachRoot(Parent root) {
        this.rootNode = Objects.requireNonNull(root, "root must not be null");
        applyTheme(currentMode);
    }

    public ThemeMode getCurrentMode() {
        return currentMode;
    }

    public boolean isDark() {
        return currentMode == ThemeMode.DARK;
    }

    public void setOnThemeChanged(Consumer<ThemeMode> onThemeChanged) {
        this.onThemeChanged = onThemeChanged;
    }

    public void toggleTheme() {
        applyTheme(currentMode == ThemeMode.DARK ? ThemeMode.LIGHT : ThemeMode.DARK);
    }

    public void applyTheme(ThemeMode mode) {
        this.currentMode = Objects.requireNonNull(mode, "mode must not be null");

        String stylesheet = mode == ThemeMode.DARK
                ? new PrimerDark().getUserAgentStylesheet()
                : new PrimerLight().getUserAgentStylesheet();
        Application.setUserAgentStylesheet(stylesheet);

        if (rootNode != null) {
            var classes = rootNode.getStyleClass();
            classes.removeAll(CLASS_DARK, CLASS_LIGHT);
            classes.add(mode == ThemeMode.DARK ? CLASS_DARK : CLASS_LIGHT);
        }

        if (onThemeChanged != null) {
            onThemeChanged.accept(mode);
        }
    }
}

