/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.ComponentEvent;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.darkroom.FilmStock;
import com.formdev.flatlaf.util.SystemFileChooser;

public class GuiTest {
    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o);
    }
    private static JButton button(Container c, String name) {
        for (Component component : c.getComponents()) {
            if (component instanceof JButton && ((JButton) component).getText().equals(name)) return (JButton) component;
            if (component instanceof Container) {
                JButton result = button((Container) component, name);
                if (result != null) return result;
            }
        }
        return null;
    }
    private static void drag(Component component, int fromX, int fromY, int toX, int toY) {
        long when = System.currentTimeMillis();
        component.dispatchEvent(new MouseEvent(component, MouseEvent.MOUSE_PRESSED, when,
            InputEvent.BUTTON1_DOWN_MASK, fromX, fromY, 1, false, MouseEvent.BUTTON1));
        component.dispatchEvent(new MouseEvent(component, MouseEvent.MOUSE_DRAGGED, when + 1,
            InputEvent.BUTTON1_DOWN_MASK, toX, toY, 1, false, MouseEvent.BUTTON1));
        component.dispatchEvent(new MouseEvent(component, MouseEvent.MOUSE_RELEASED, when + 2,
            0, toX, toY, 1, false, MouseEvent.BUTTON1));
    }
    private static void collectSliders(Container c, List<JSlider> sliders) {
        for (Component component : c.getComponents()) {
            if (component instanceof JSlider) sliders.add((JSlider) component);
            if (component instanceof Container) collectSliders((Container) component, sliders);
        }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("darkroom-gui-test-");
        Preferences preferences = Preferences.userRoot().node("darkroom-test-" + java.util.UUID.randomUUID());
        try {
            Path photo = dir.resolve("photo.jpg");
            ImageIO.write(new BufferedImage(100, 80, BufferedImage.TYPE_INT_RGB), "jpeg", photo.toFile());
            Path second = dir.resolve("second.jpg");
            ImageIO.write(new BufferedImage(100, 80, BufferedImage.TYPE_INT_RGB), "jpeg", second.toFile());
            final Object[] app = new Object[1];
            SwingUtilities.invokeAndWait(() -> {
                try {
                    SystemFileChooser photoChooser = DarkroomDesktop.createPhotoChooser();
                    if (!photoChooser.isMultiSelectionEnabled())
                        throw new AssertionError("photo picker should allow multi-selection");
                    if (!"Select photos".equals(photoChooser.getDialogTitle()))
                        throw new AssertionError("photo picker title missing");
                    if (!(photoChooser.getFileFilter() instanceof SystemFileChooser.FileNameExtensionFilter))
                        throw new AssertionError("photo picker should use the supported image filter");
                    String[] photoExtensions =
                        ((SystemFileChooser.FileNameExtensionFilter) photoChooser.getFileFilter()).getExtensions();
                    if (!Arrays.equals(photoExtensions,
                            new String[] {"jpg", "jpeg", "arw", "dng", "nef", "cr2", "raf"}))
                        throw new AssertionError("photo picker extensions do not match supported input formats");
                    DarkroomDesktop frame = new DarkroomDesktop(preferences);
                    if (frame.getIconImages().size() != 7) throw new AssertionError("application window icon sizes missing");
                    if (frame.getIconImages().get(0).getWidth(null) != 16
                            || frame.getIconImages().get(6).getWidth(null) != 256)
                        throw new AssertionError("application window icon dimensions");
                    app[0] = frame;
                    Method add = frame.getClass().getDeclaredMethod("addFiles", java.util.List.class);
                    add.setAccessible(true);
                    add.invoke(frame, Arrays.asList(photo.toFile()));
                    JTable table = (JTable) field(frame, "table");
                    if (table.getRowCount() != 1) throw new AssertionError("photo not queued");
                    JCheckBox allBalance = (JCheckBox) field(frame, "batchWhiteBalance");
                    if (allBalance.isSelected() || !Boolean.FALSE.equals(table.getValueAt(0, 3)))
                        throw new AssertionError("auto white balance must default off");
                    if (table.getColumnClass(3) != Boolean.class || !table.isCellEditable(0, 3))
                        throw new AssertionError("per-photo checkbox missing");
                    allBalance.doClick();
                    if (!Boolean.TRUE.equals(table.getValueAt(0, 3)))
                        throw new AssertionError("global white balance not applied");
                    add.invoke(frame, Arrays.asList(second.toFile()));
                    if (table.getRowCount() != 2 || !Boolean.TRUE.equals(table.getValueAt(1, 3)))
                        throw new AssertionError("new photos should inherit global white balance");
                    table.setValueAt(false, 1, 3);
                    if (!Boolean.TRUE.equals(table.getValueAt(0, 3)) || !Boolean.FALSE.equals(table.getValueAt(1, 3)))
                        throw new AssertionError("per-photo override not applied");
                    allBalance.doClick();
                    if (!Boolean.FALSE.equals(table.getValueAt(0, 3)) || !Boolean.FALSE.equals(table.getValueAt(1, 3)))
                        throw new AssertionError("global white balance not cleared");
                    allBalance.doClick();
                    table.setValueAt(false, 1, 3);
                    JComboBox<?> combo = (JComboBox<?>) field(frame, "batchFilm");
                    for (String id : new String[] {"hp5plus400", "ultramax400"}) {
                        boolean found = false;
                        for (int i = 0; i < combo.getItemCount(); i++) {
                            FilmStock stock = (FilmStock) combo.getItemAt(i);
                            if (!stock.id.equals(id)) continue;
                            combo.setSelectedIndex(i);
                            button(frame, "Apply to all").doClick();
                            if (table.getValueAt(0, 1) != stock) throw new AssertionError("film not applied: " + id);
                            found = true;
                            break;
                        }
                        if (!found) throw new AssertionError("film missing from picker: " + id);
                    }
                    combo.setSelectedIndex(1);
                    button(frame, "Apply to all").doClick();
                    if (table.getValueAt(0, 1) != combo.getSelectedItem()) throw new AssertionError("batch film not applied");
                    combo.setSelectedIndex(0);
                    table.setValueAt(combo.getSelectedItem(), 0, 1);
                    if (table.getValueAt(0, 1) != combo.getSelectedItem()) throw new AssertionError("per-photo film not applied");
                    ((JTextField) field(frame, "output")).setText(dir.toString());
                    frame.setVisible(true);
                    table.setRowSelectionInterval(0, 0);
                    JButton previewButton = button(frame, "Show preview");
                    if (previewButton == null) throw new AssertionError("preview toggle missing");
                    previewButton.doClick();
                    if (!Boolean.TRUE.equals(field(frame, "previewVisible")))
                        throw new AssertionError("preview workspace did not open");
                    Object originalCard = field(frame, "originalPreview");
                    Object filmCard = field(frame, "filmPreview");
                    Method getZoomButton = originalCard.getClass().getDeclaredMethod("getZoomButton", int.class);
                    Method getZoom = originalCard.getClass().getDeclaredMethod("getZoomDenominator");
                    Method getFilmZoom = filmCard.getClass().getDeclaredMethod("getZoomDenominator");
                    getZoomButton.setAccessible(true);
                    getZoom.setAccessible(true);
                    getFilmZoom.setAccessible(true);
                    JCheckBox linkViews = (JCheckBox) field(frame, "linkViews");
                    if (!linkViews.isSelected()) throw new AssertionError("linked preview views must be enabled by default");

                    for (int denominator : new int[] {1, 2, 4, 0}) {
                        JToggleButton zoom = (JToggleButton) getZoomButton.invoke(originalCard, denominator);
                        if (zoom == null) throw new AssertionError("missing original preview zoom control: " + denominator);
                        zoom.doClick();
                        if (((Integer) getZoom.invoke(originalCard)) != denominator
                                || ((Integer) getFilmZoom.invoke(filmCard)) != denominator)
                            throw new AssertionError("zoom change was not synchronized from the original pane: " + denominator);
                    }
                    JToggleButton filmZoomButton = (JToggleButton) getZoomButton.invoke(filmCard, 2);
                    filmZoomButton.doClick();
                    if (((Integer) getZoom.invoke(originalCard)) != 2
                            || ((Integer) getFilmZoom.invoke(filmCard)) != 2)
                        throw new AssertionError("zoom change was not synchronized from the film pane");

                    Object originalCanvas = field(originalCard, "canvas");
                    Object filmCanvas = field(filmCard, "canvas");
                    Method setImage = originalCanvas.getClass().getDeclaredMethod("setImage", BufferedImage.class);
                    Method setSize = originalCanvas.getClass().getMethod("setSize", int.class, int.class);
                    Method setZoom = originalCanvas.getClass().getDeclaredMethod("setZoomDenominator", int.class);
                    Method displayScale = originalCanvas.getClass().getDeclaredMethod("displayScale");
                    Method getCenterX = originalCanvas.getClass().getDeclaredMethod("getCenterX");
                    Method getCenterY = originalCanvas.getClass().getDeclaredMethod("getCenterY");
                    setImage.setAccessible(true);
                    setZoom.setAccessible(true);
                    displayScale.setAccessible(true);
                    getCenterX.setAccessible(true);
                    getCenterY.setAccessible(true);
                    setSize.invoke(originalCanvas, 100, 60);
                    setSize.invoke(filmCanvas, 100, 50);
                    setImage.invoke(originalCanvas, new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB));
                    setImage.invoke(filmCanvas, new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB));

                    double[] expectedScales = {1.0, 0.5, 0.25, 0.5};
                    int[] zoomModes = {1, 2, 4, 0};
                    for (int i = 0; i < zoomModes.length; i++) {
                        setZoom.invoke(originalCanvas, zoomModes[i]);
                        double actualScale = (Double) displayScale.invoke(originalCanvas);
                        if (Math.abs(actualScale - expectedScales[i]) > 0.000001)
                            throw new AssertionError("preview zoom scale incorrect for mode " + zoomModes[i] + ": " + actualScale);
                        if (((Integer) getZoom.invoke(originalCard)) != zoomModes[i]
                                || ((Integer) getFilmZoom.invoke(filmCard)) != zoomModes[i])
                            throw new AssertionError("programmatic zoom was not synchronized: " + zoomModes[i]);
                    }

                    setZoom.invoke(originalCanvas, 1);
                    drag((Component) originalCanvas, 50, 30, 55, 35);
                    double originalCenterX = (Double) getCenterX.invoke(originalCanvas);
                    double filmCenterX = (Double) getCenterX.invoke(filmCanvas);
                    double originalCenterY = (Double) getCenterY.invoke(originalCanvas);
                    double filmCenterY = (Double) getCenterY.invoke(filmCanvas);
                    if (Math.abs(originalCenterX - filmCenterX) > 0.000001
                            || Math.abs(originalCenterY - filmCenterY) > 0.000001
                            || Math.abs(originalCenterX - 0.475) > 0.000001
                            || Math.abs(originalCenterY - 0.45) > 0.000001)
                        throw new AssertionError("dragging the original pane did not synchronize the shared image centre");
                    drag((Component) filmCanvas, 50, 25, 54, 28);
                    originalCenterX = (Double) getCenterX.invoke(originalCanvas);
                    filmCenterX = (Double) getCenterX.invoke(filmCanvas);
                    originalCenterY = (Double) getCenterY.invoke(originalCanvas);
                    filmCenterY = (Double) getCenterY.invoke(filmCanvas);
                    if (Math.abs(originalCenterX - filmCenterX) > 0.000001
                            || Math.abs(originalCenterY - filmCenterY) > 0.000001
                            || Math.abs(originalCenterX - 0.455) > 0.000001
                            || Math.abs(originalCenterY - 0.42) > 0.000001)
                        throw new AssertionError("dragging the film pane did not synchronize the shared image centre");

                    setSize.invoke(originalCanvas, 100, 90);
                    ((Component) originalCanvas).dispatchEvent(new ComponentEvent(
                        (Component) originalCanvas, ComponentEvent.COMPONENT_RESIZED));
                    originalCenterY = (Double) getCenterY.invoke(originalCanvas);
                    filmCenterY = (Double) getCenterY.invoke(filmCanvas);
                    if (Math.abs(originalCenterY - filmCenterY) > 0.000001
                            || Math.abs(originalCenterY - 0.45) > 0.000001)
                        throw new AssertionError("resizing a preview pane did not keep both views on the same image centre");

                    // A larger pane can fit the full image while the smaller pane is still cropped.
                    // Dragging the cropped pane must still move both image centres together.
                    setSize.invoke(originalCanvas, 250, 150);
                    ((Component) originalCanvas).dispatchEvent(new ComponentEvent(
                        (Component) originalCanvas, ComponentEvent.COMPONENT_RESIZED));
                    setSize.invoke(filmCanvas, 100, 50);
                    ((Component) filmCanvas).dispatchEvent(new ComponentEvent(
                        (Component) filmCanvas, ComponentEvent.COMPONENT_RESIZED));
                    setImage.invoke(originalCanvas, new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB));
                    setImage.invoke(filmCanvas, new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB));
                    setZoom.invoke(originalCanvas, 1);
                    drag((Component) filmCanvas, 50, 25, 55, 30);
                    originalCenterX = (Double) getCenterX.invoke(originalCanvas);
                    filmCenterX = (Double) getCenterX.invoke(filmCanvas);
                    originalCenterY = (Double) getCenterY.invoke(originalCanvas);
                    filmCenterY = (Double) getCenterY.invoke(filmCanvas);
                    if (Math.abs(originalCenterX - filmCenterX) > 0.000001
                            || Math.abs(originalCenterY - filmCenterY) > 0.000001
                            || Math.abs(originalCenterX - 0.475) > 0.000001
                            || Math.abs(originalCenterY - 0.45) > 0.000001)
                        throw new AssertionError("panning the cropped pane did not move the full-fit pane to the same image centre");

                    linkViews.doClick();
                    ((JToggleButton) getZoomButton.invoke(filmCard, 4)).doClick();
                    if (((Integer) getZoom.invoke(originalCard)) != 1
                            || ((Integer) getFilmZoom.invoke(filmCard)) != 4)
                        throw new AssertionError("unlinked panes should zoom independently");
                    linkViews.doClick();
                    if (((Integer) getZoom.invoke(originalCard)) != 1
                            || ((Integer) getFilmZoom.invoke(filmCard)) != 1)
                        throw new AssertionError("relinking should synchronize the film pane to the original pane");
                    button(frame, "Hide preview").doClick();
                    if (Boolean.TRUE.equals(field(frame, "previewVisible")))
                        throw new AssertionError("preview workspace did not close");
                    Timer timer = new Timer(300, event -> {
                        for (Window window : Window.getWindows()) {
                            if (!(window instanceof JDialog) || !window.isShowing()) continue;
                            List<JSlider> sliders = new ArrayList<>();
                            collectSliders((Container) window, sliders);
                            if (sliders.size() != 8) throw new AssertionError("expected eight settings sliders");
                            sliders.get(5).setValue(0);
                            JButton ok = button((Container) window, "OK");
                            if (ok == null) throw new AssertionError("settings confirmation missing");
                            ok.doClick();
                            ((Timer) event.getSource()).stop();
                            return;
                        }
                    });
                    timer.start();
                    button(frame, "Film settings").doClick();
                    if (!"Custom".equals(table.getValueAt(0, 2))) throw new AssertionError("slider setting not applied");
                    FilmStock selectedFilm = (FilmStock) combo.getSelectedItem();
                    FilmStock rowFilm = (FilmStock) table.getValueAt(0, 1);
                    Field filmsField = frame.getClass().getDeclaredField("films");
                    filmsField.setAccessible(true);
                    filmsField.set(frame, Profiles.load(null));
                    Method refresh = frame.getClass().getDeclaredMethod("updateFilms");
                    refresh.setAccessible(true);
                    refresh.invoke(frame);
                    if (!((FilmStock) combo.getSelectedItem()).id.equals(selectedFilm.id))
                        throw new AssertionError("batch film selection not preserved");
                    if (!((FilmStock) table.getValueAt(0, 1)).id.equals(rowFilm.id)
                            || !"Custom".equals(table.getValueAt(0, 2)))
                        throw new AssertionError("photo film or settings not preserved");
                    if (!Boolean.TRUE.equals(table.getValueAt(0, 3)) || !Boolean.FALSE.equals(table.getValueAt(1, 3)))
                        throw new AssertionError("white balance selection not preserved");
                    JComboBox<?> editor = (JComboBox<?>) ((DefaultCellEditor) table.getColumnModel()
                        .getColumn(1).getCellEditor()).getComponent();
                    for (int i = 0; i < combo.getItemCount(); i++) {
                        if (!((FilmStock) combo.getItemAt(i)).id.equals(((FilmStock) editor.getItemAt(i)).id))
                            throw new AssertionError("photo and batch pickers have different ordering");
                    }
                    button(frame, "Develop").doClick();
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            boolean finished = false;
            for (int i = 0; i < 200; i++) {
                final String[] text = new String[1];
                SwingUtilities.invokeAndWait(() -> {
                    try { text[0] = ((JLabel) field(app[0], "status")).getText(); }
                    catch (Exception e) { throw new RuntimeException(e); }
                });
                if (text[0].startsWith("Finished.")) { finished = true; break; }
                Thread.sleep(100);
            }
            if (!finished) throw new AssertionError("batch did not finish");
            long outputs;
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                outputs = files.filter(p -> p.getFileName().toString().startsWith("photo-")).count();
            }
            if (outputs != 1) throw new AssertionError("developed JPEG missing");
            Path firstResult, secondResult;
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                firstResult = files.filter(p -> p.getFileName().toString().startsWith("photo-")).findFirst().orElseThrow();
            }
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                secondResult = files.filter(p -> p.getFileName().toString().startsWith("second-")).findFirst().orElseThrow();
            }
            String firstMetadata = new String(Files.readAllBytes(firstResult), java.nio.charset.StandardCharsets.ISO_8859_1);
            String secondMetadata = new String(Files.readAllBytes(secondResult), java.nio.charset.StandardCharsets.ISO_8859_1);
            if (!firstMetadata.contains("autoWhiteBalance=true") || secondMetadata.contains("autoWhiteBalance=true"))
                throw new AssertionError("per-photo white balance lost in processing");
            SwingUtilities.invokeAndWait(() -> ((JFrame) app[0]).dispose());
            System.out.println("Desktop GUI batch test passed.");
        } finally {
            preferences.removeNode();
            try (java.util.stream.Stream<Path> files = Files.walk(dir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.delete(p); } catch (Exception e) { throw new RuntimeException(e); }
                });
            }
        }
    }
}
