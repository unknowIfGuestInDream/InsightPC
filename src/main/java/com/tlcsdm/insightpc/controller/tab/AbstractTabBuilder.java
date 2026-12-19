package com.tlcsdm.insightpc.controller.tab;

import com.tlcsdm.insightpc.config.I18N;
import com.tlcsdm.insightpc.service.SystemInfoService;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Base class for tab builders providing shared UI helper methods.
 */
public abstract class AbstractTabBuilder {

    private static final String NOT_AVAILABLE_KEY = "power.notAvailable";

    protected final SystemInfoService systemInfoService;
    protected final ScheduledExecutorService scheduler;

    protected AbstractTabBuilder(SystemInfoService systemInfoService, ScheduledExecutorService scheduler) {
        this.systemInfoService = systemInfoService;
        this.scheduler = scheduler;
    }

    /**
     * Build and return the tab.
     */
    public abstract Tab build();

    /**
     * Schedule a periodic refresh that only runs while the tab is visible to the user, i.e.
     * it is the selected tab and its window is showing and not minimized. The refresh also runs
     * once each time the tab becomes visible so switching tabs shows fresh data immediately, and
     * runs never overlap. Pausing hidden tabs keeps long-running CPU and I/O load low during
     * extended sessions.
     *
     * @param tab     the tab the refresh belongs to
     * @param refresh the refresh action, executed on a background thread
     * @param period  the polling period while the tab is visible
     * @param unit    the time unit of {@code period}
     */
    protected void scheduleVisibleRefresh(Tab tab, Runnable refresh, long period, TimeUnit unit) {
        AtomicBoolean running = new AtomicBoolean(false);
        Runnable guarded = () -> {
            if (!running.compareAndSet(false, true)) {
                return;
            }
            try {
                refresh.run();
            } finally {
                running.set(false);
            }
        };
        BooleanSupplier visible = trackTabVisibility(tab, () -> scheduler.execute(guarded));
        scheduler.scheduleAtFixedRate(() -> {
            if (visible.getAsBoolean()) {
                guarded.run();
            }
        }, period, period, unit);
    }

    /**
     * Track whether a tab is visible to the user. The returned supplier is thread-safe and can be
     * polled from background threads to skip work the user cannot see. The supplier is {@code true}
     * only while the tab is selected and its window is showing and not minimized. The optional
     * {@code onShown} callback runs on the JavaFX thread each time the tab transitions to visible.
     *
     * @param tab     the tab to observe
     * @param onShown action to run when the tab becomes visible, or {@code null}
     * @return a supplier reporting the current visibility
     */
    protected BooleanSupplier trackTabVisibility(Tab tab, Runnable onShown) {
        AtomicBoolean visible = new AtomicBoolean(false);
        Runnable recompute = () -> {
            boolean nowVisible = resolveTabVisible(tab);
            boolean wasVisible = visible.getAndSet(nowVisible);
            if (nowVisible && !wasVisible && onShown != null) {
                onShown.run();
            }
        };
        tab.selectedProperty().addListener((obs, was, isNow) -> recompute.run());
        onceAvailable(tab.tabPaneProperty(), tabPane ->
            onceAvailable(tabPane.sceneProperty(), scene ->
                onceAvailable(scene.windowProperty(), window -> {
                    window.showingProperty().addListener((obs, was, isNow) -> recompute.run());
                    if (window instanceof Stage stage) {
                        stage.iconifiedProperty().addListener((obs, was, isNow) -> recompute.run());
                    }
                    recompute.run();
                })));
        recompute.run();
        return visible::get;
    }

    /**
     * Decide whether a tab should refresh based on its visibility state. Extracted for testing.
     */
    static boolean isVisibleForRefresh(boolean tabSelected, boolean windowShowing, boolean windowIconified) {
        return tabSelected && windowShowing && !windowIconified;
    }

    private static boolean resolveTabVisible(Tab tab) {
        if (!tab.isSelected()) {
            return false;
        }
        Window window = resolveWindow(tab);
        if (window == null) {
            // Not attached to a shown window yet; treat the selected tab as visible so its first
            // refresh still runs and populates data.
            return true;
        }
        boolean iconified = window instanceof Stage stage && stage.isIconified();
        return isVisibleForRefresh(true, window.isShowing(), iconified);
    }

    private static Window resolveWindow(Tab tab) {
        TabPane tabPane = tab.getTabPane();
        if (tabPane == null) {
            return null;
        }
        Scene scene = tabPane.getScene();
        return scene == null ? null : scene.getWindow();
    }

    private static <T> void onceAvailable(ObservableValue<T> value, Consumer<T> consumer) {
        T current = value.getValue();
        if (current != null) {
            consumer.accept(current);
            return;
        }
        value.addListener(new ChangeListener<T>() {
            @Override
            public void changed(ObservableValue<? extends T> observable, T previous, T updated) {
                if (updated != null) {
                    observable.removeListener(this);
                    consumer.accept(updated);
                }
            }
        });
    }

    protected FontIcon createTabIcon(Ikon icon) {
        FontIcon fontIcon = new FontIcon(icon);
        fontIcon.setIconSize(16);
        return fontIcon;
    }

    protected Label createSectionLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("section-label");
        return label;
    }

    protected Label createSectionLabel(Ikon icon, String text) {
        Label label = createSectionLabel(text);
        FontIcon fontIcon = new FontIcon(icon);
        fontIcon.setIconSize(16);
        label.setGraphic(fontIcon);
        label.setGraphicTextGap(8);
        return label;
    }

    protected GridPane createInfoGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(15);
        grid.setVgap(5);
        grid.setPadding(new Insets(5, 0, 5, 10));
        ColumnConstraints keyCol = new ColumnConstraints();
        keyCol.setMinWidth(160);
        keyCol.setPrefWidth(180);
        ColumnConstraints valCol = new ColumnConstraints();
        valCol.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(keyCol, valCol);
        return grid;
    }

    protected void addGridRow(GridPane grid, int row, String key, String value) {
        Label keyLabel = new Label(key + ":");
        keyLabel.getStyleClass().add("key-label");
        Label valLabel = new Label(value != null ? value : "N/A");
        valLabel.setWrapText(true);
        grid.add(keyLabel, 0, row);
        grid.add(valLabel, 1, row);
    }

    /**
     * Add a grid row with a read-only TextField value. Used by detail-oriented tabs
     * for selectable/copyable text display.
     */
    protected void addReadOnlyGridRow(GridPane grid, int row, String key, String value) {
        Label keyLabel = new Label(key + ":");
        keyLabel.getStyleClass().add("key-label");

        TextField valueField = new TextField(normalizeFieldValue(value));
        valueField.setEditable(false);
        valueField.getStyleClass().add("detail-value-field");
        GridPane.setHgrow(valueField, Priority.ALWAYS);

        grid.add(keyLabel, 0, row);
        grid.add(valueField, 1, row);
    }

    protected HBox createOverviewRow(Ikon icon, String label, String value) {
        FontIcon fontIcon = new FontIcon(icon);
        fontIcon.setIconSize(18);

        Label nameLabel = new Label(label);
        nameLabel.getStyleClass().add("key-label");
        nameLabel.setMinWidth(120);
        nameLabel.setPrefWidth(120);

        Label valueLabel = new Label(value != null ? value : "N/A");
        valueLabel.setWrapText(true);

        HBox row = new HBox(10, fontIcon, nameLabel, valueLabel);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("info-row");
        return row;
    }

    /**
     * Normalize a field value for display: trims whitespace, replaces null/empty with N/A text.
     */
    static String normalizeFieldValue(String value) {
        if (value == null) {
            return I18N.get(NOT_AVAILABLE_KEY);
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? I18N.get(NOT_AVAILABLE_KEY) : trimmed;
    }

    /**
     * Normalize a disk type value for display.
     */
    static String formatDiskType(String diskType) {
        return normalizeFieldValue(diskType);
    }

    /**
     * Calculate a usage ratio (0.0 to 1.0) from used and total values.
     */
    static double calculateUsage(long used, long total) {
        if (total <= 0) {
            return 0;
        }
        return Math.min(Math.max((double) used / total, 0), 1.0);
    }

    /**
     * Format a usage ratio as a percent string (e.g. "75%").
     */
    static String formatPercentText(double usage) {
        return String.format("%.0f%%", usage * 100);
    }
}
