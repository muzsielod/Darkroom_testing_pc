/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import org.darkroom.FilmStock;
import org.darkroom.DevelopSettings;
import com.formdev.flatlaf.util.SystemFileChooser;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumn;
import javax.imageio.ImageIO;

public final class DarkroomDesktop extends JFrame {
    private final Preferences prefs;
    private List<FilmStock> films;
    private final List<Row> rows = new ArrayList<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JScrollPane tableScroll = new JScrollPane(table);
    private final JPanel centerHost = new JPanel(new BorderLayout());
    private final PreviewCard originalPreview = new PreviewCard("ORIGINAL");
    private final PreviewCard filmPreview = new PreviewCard("FILM LOOK");
    private final JSplitPane previewStack = new JSplitPane(JSplitPane.VERTICAL_SPLIT, originalPreview, filmPreview);
    private final JSplitPane workspace = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final JButton previewToggle = new JButton("Show preview");
    private final JCheckBox linkViews = new JCheckBox("Link views", true);
    private final PreviewViewLink previewViewLink = new PreviewViewLink();
    private SwingWorker<Processor.PreviewImages, Void> previewWorker;
    private int previewGeneration;
    private boolean previewVisible;
    private final JComboBox<FilmStock> batchFilm = new JComboBox<>();
    private final JCheckBox batchWhiteBalance = new JCheckBox("Auto white balance for all");
    private final JTextField output = new JTextField(32);
    private final JLabel status = new JLabel("Drop JPEG or RAW photos here, or choose Add photos.");
    private final JProgressBar progress = new JProgressBar();
    private final List<JComponent> controls = new ArrayList<>();
    private Path decoder;

    private static final class Row {
        final Path path;
        FilmStock film;
        DevelopSettings settings;
        boolean autoWhiteBalance;
        Row(Path path, FilmStock film, boolean autoWhiteBalance) {
            this.path = path;
            this.autoWhiteBalance = autoWhiteBalance;
            setFilm(film);
        }
        Row(Path path, FilmStock film, DevelopSettings settings, boolean autoWhiteBalance) {
            this.path = path; this.film = film; this.settings = FilmSettings.copy(settings);
            this.autoWhiteBalance = autoWhiteBalance;
        }
        void setFilm(FilmStock film) {
            this.film = film;
            this.settings = DevelopSettings.forStock(film);
        }
    }

    private DarkroomDesktop() throws IOException {
        this(Preferences.userNodeForPackage(DarkroomDesktop.class));
    }

    DarkroomDesktop(Preferences prefs) throws IOException {
        super("Darkroom - Windows");
        this.prefs = prefs;
        previewViewLink.attach(originalPreview.canvas, filmPreview.canvas);
        try (java.io.InputStream icon = DarkroomDesktop.class.getResourceAsStream("/camera-icon.png")) {
            if (icon == null) throw new IOException("Application icon is missing");
            java.awt.image.BufferedImage image = ImageIO.read(icon);
            if (image == null) throw new IOException("Application icon is invalid");
            setIconImages(CameraIcon.windowIcons(image));
        }
        String defaultDecoder = Paths.get(System.getProperty("darkroom.appdir", System.getProperty("user.dir")), "dcraw.exe").toString();
        decoder = Paths.get(prefs.get("decoder", defaultDecoder));
        String directory = prefs.get("profiles", "");
        if (directory.isEmpty()) {
            films = Profiles.load(null);
        } else {
            try {
                films = Profiles.load(Paths.get(directory));
            } catch (IOException | java.nio.file.InvalidPathException e) {
                films = Profiles.load(null);
                prefs.remove("profiles");
                JOptionPane.showMessageDialog(null, "Could not load the saved custom film folder:\n" + e.getMessage()
                    + "\nBuilt-in films are available. Choose the folder again after correcting the problem.",
                    "Custom films unavailable", JOptionPane.WARNING_MESSAGE);
            }
        }
        buildUi();
        updateFilms();
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(900, 600);
        setLocationRelativeTo(null);
    }

    private void buildUi() {
        setLayout(new BorderLayout(8, 8));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        addButton(top, "Add photos", this::choosePhotos);
        addButton(top, "Remove selected", this::removeSelected);
        top.add(new JLabel("Film for all:"));
        top.add(batchFilm);
        controls.add(batchFilm);
        addButton(top, "Apply to all", () -> {
            FilmStock film = (FilmStock) batchFilm.getSelectedItem();
            for (Row row : rows) row.setFilm(film);
            model.fireTableDataChanged();
            refreshPreview();
        });
        addButton(top, "Film settings", this::editSettings);
        previewToggle.addActionListener(e -> togglePreview(!previewVisible));
        top.add(previewToggle);
        controls.add(previewToggle);
        linkViews.setToolTipText("Synchronize zoom and pan between Original and Film Look previews");
        linkViews.addActionListener(e -> previewViewLink.setLinked(linkViews.isSelected()));
        top.add(linkViews);
        controls.add(linkViews);
        batchWhiteBalance.setToolTipText("Apply automatic white balance to all photos and newly added photos");
        batchWhiteBalance.addActionListener(e -> {
            if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
            for (Row row : rows) row.autoWhiteBalance = batchWhiteBalance.isSelected();
            model.fireTableDataChanged();
            refreshPreview();
        });
        top.add(batchWhiteBalance);
        controls.add(batchWhiteBalance);
        add(top, BorderLayout.NORTH);
        table.setRowHeight(26);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        TransferHandler drop = new TransferHandler() {
            public boolean canImport(TransferSupport support) {
                return table.isEnabled() && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                try {
                    Object value = support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (!(value instanceof List<?>)) return false;
                    List<File> files = new ArrayList<>();
                    for (Object item : (List<?>) value) if (item instanceof File) files.add((File) item);
                    addFiles(files);
                    return true;
                } catch (Exception e) {
                    showError("Could not add photos", e);
                    return false;
                }
            }
        };
        table.setTransferHandler(drop);
        tableScroll.setTransferHandler(drop);
        workspace.setResizeWeight(0.48);
        workspace.setDividerLocation(0.48);
        workspace.setContinuousLayout(true);
        previewStack.setResizeWeight(0.5);
        previewStack.setDividerLocation(0.5);
        centerHost.add(tableScroll, BorderLayout.CENTER);
        add(centerHost, BorderLayout.CENTER);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) refreshPreview();
        });

        JPanel bottom = new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        JPanel destination = new JPanel(new FlowLayout(FlowLayout.LEFT));
        destination.add(new JLabel("Output folder:"));
        output.setText(prefs.get("output", Paths.get(System.getProperty("user.home"), "Pictures").toString()));
        destination.add(output);
        controls.add(output);
        addButton(destination, "Browse", this::chooseOutput);
        addButton(destination, "Develop", this::start);
        bottom.add(destination);
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT));
        addButton(options, "Custom film folder", this::chooseProfiles);
        addButton(options, "RAW decoder", this::chooseDecoder);
        bottom.add(options);
        progress.setStringPainted(true);
        bottom.add(progress);
        bottom.add(status);
        add(bottom, BorderLayout.SOUTH);
        controls.add(table);
    }

    private void togglePreview(boolean visible) {
        if (previewVisible == visible) return;
        previewVisible = visible;
        centerHost.removeAll();
        if (visible) {
            centerHost.remove(tableScroll);
            workspace.setLeftComponent(tableScroll);
            workspace.setRightComponent(previewStack);
            centerHost.add(workspace, BorderLayout.CENTER);
            SwingUtilities.invokeLater(() -> {
                workspace.setDividerLocation(0.48);
                previewStack.setDividerLocation(0.5);
            });
            previewToggle.setText("Hide preview");
            refreshPreview();
        } else {
            previewGeneration++;
            cancelPreview();
            centerHost.remove(workspace);
            workspace.setLeftComponent(null);
            workspace.setRightComponent(null);
            centerHost.add(tableScroll, BorderLayout.CENTER);
            previewToggle.setText("Show preview");
        }
        centerHost.revalidate();
        centerHost.repaint();
    }

    private void refreshPreview() {
        if (!previewVisible) return;
        int viewRow = table.getSelectedRow();
        if (viewRow < 0 && table.getRowCount() > 0) viewRow = 0;
        if (viewRow < 0 || viewRow >= table.getRowCount()) {
            cancelPreview();
            originalPreview.setImage(null, "Add or select a photograph");
            filmPreview.setImage(null, "The developed preview will appear here");
            return;
        }
        final Row row = rows.get(table.convertRowIndexToModel(viewRow));
        final FilmStock selectedFilm = row.film;
        final DevelopSettings selectedSettings = FilmSettings.copy(row.settings);
        final boolean autoWhiteBalance = row.autoWhiteBalance;
        final Path selectedPath = row.path;
        final int generation = ++previewGeneration;
        cancelPreview();
        originalPreview.setTitle("ORIGINAL — " + selectedPath.getFileName());
        filmPreview.setTitle("FILM LOOK — " + selectedFilm.name);
        originalPreview.setImage(null, "Loading original preview…");
        filmPreview.setImage(null, "Rendering " + selectedFilm.name + "…");
        final Path selectedDecoder = decoder;
        previewWorker = new SwingWorker<Processor.PreviewImages, Void>() {
            protected Processor.PreviewImages doInBackground() throws Exception {
                return Processor.preview(selectedPath, selectedFilm, selectedSettings,
                    selectedDecoder, autoWhiteBalance, 1400);
            }
            protected void done() {
                if (generation != previewGeneration || isCancelled() || !previewVisible) return;
                try {
                    Processor.PreviewImages images = get();
                    originalPreview.setImage(images.original, null);
                    filmPreview.setImage(images.developed, null);
                    status.setText("Preview: " + selectedPath.getFileName() + " — " + selectedFilm.name);
                } catch (java.util.concurrent.CancellationException ignored) {
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    originalPreview.setImage(null, "Could not load preview");
                    filmPreview.setImage(null, cause.getMessage());
                    status.setText("Preview error: " + cause.getMessage());
                }
            }
        };
        previewWorker.execute();
    }

    private void cancelPreview() {
        if (previewWorker != null && !previewWorker.isDone()) previewWorker.cancel(true);
        previewWorker = null;
    }

    /**
     * Keeps both preview panes focused on the same point in the rendered image.
     * The shared centre is normalized so the panes remain aligned even when their
     * viewport dimensions differ.
     */
    private static final class PreviewViewLink {
        private ImageCanvas original;
        private ImageCanvas developed;
        private boolean linked = true;
        private boolean syncing;

        void attach(ImageCanvas original, ImageCanvas developed) {
            this.original = original;
            this.developed = developed;
            original.setViewChangeListener(() -> viewChanged(original));
            developed.setViewChangeListener(() -> viewChanged(developed));
        }

        void setLinked(boolean value) {
            if (linked == value) return;
            linked = value;
            if (linked) synchronize(original);
        }

        private void viewChanged(ImageCanvas source) {
            if (linked && !syncing) synchronize(source);
        }

        private void synchronize(ImageCanvas source) {
            if (source == null || original == null || developed == null) return;
            int denominator = source.getZoomDenominator();
            double centerX = clampSharedCenter(source.getCenterX(), denominator, true);
            double centerY = clampSharedCenter(source.getCenterY(), denominator, false);
            syncing = true;
            try {
                original.applyViewState(denominator, centerX, centerY);
                developed.applyViewState(denominator, centerX, centerY);
            } finally {
                syncing = false;
            }
        }

        private double clampSharedCenter(double requested, int denominator, boolean horizontal) {
            double lower = 0.0;
            double upper = 1.0;
            ImageCanvas[] canvases = {original, developed};
            for (ImageCanvas canvas : canvases) {
                if (canvas == null || canvas.image == null) continue;
                int viewport = horizontal ? canvas.getWidth() : canvas.getHeight();
                if (viewport <= 0) continue;
                int imagePixels = horizontal ? canvas.image.getWidth() : canvas.image.getHeight();
                double displayedPixels = imagePixels * canvas.displayScale(denominator);
                if (displayedPixels <= 0.0) continue;
                double halfVisible = viewport >= displayedPixels
                    ? 0.0 : viewport / displayedPixels / 2.0;
                lower = Math.max(lower, halfVisible);
                upper = Math.min(upper, 1.0 - halfVisible);
            }
            if (lower > upper) return 0.5;
            return Math.max(lower, Math.min(upper, requested));
        }
    }

    private static final class PreviewCard extends JPanel {
        private final JLabel title = new JLabel();
        private final JLabel message = new JLabel(" ", SwingConstants.CENTER);
        private final ImageCanvas canvas = new ImageCanvas();
        private final java.util.Map<Integer, JToggleButton> zoomButtons = new java.util.LinkedHashMap<>();

        PreviewCard(String heading) {
            super(new BorderLayout(4, 4));
            setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
            title.setText(heading);
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD, 12f));
            title.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
            JPanel header = new JPanel(new BorderLayout(6, 0));
            header.add(title, BorderLayout.CENTER);
            JPanel zoomBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            ButtonGroup zoomGroup = new ButtonGroup();
            addZoomButton(zoomBar, zoomGroup, "Fit", 0);
            addZoomButton(zoomBar, zoomGroup, "1:1", 1);
            addZoomButton(zoomBar, zoomGroup, "1:2", 2);
            addZoomButton(zoomBar, zoomGroup, "1:4", 4);
            zoomButtons.get(0).setSelected(true);
            header.add(zoomBar, BorderLayout.EAST);
            message.setForeground(new Color(190, 190, 190));
            message.setFont(message.getFont().deriveFont(11f));
            add(header, BorderLayout.NORTH);
            add(canvas, BorderLayout.CENTER);
            add(message, BorderLayout.SOUTH);
            setMinimumSize(new Dimension(220, 140));
        }
        private void addZoomButton(JPanel bar, ButtonGroup group, String label, int denominator) {
            JToggleButton button = new JToggleButton(label);
            button.setMargin(new java.awt.Insets(2, 7, 2, 7));
            button.setFocusable(false);
            button.setToolTipText(denominator == 0 ? "Fit the whole preview in this panel"
                : "Display at 1:" + denominator + " scale (relative to the rendered preview)");
            button.addActionListener(e -> setZoomDenominator(denominator));
            group.add(button);
            bar.add(button);
            zoomButtons.put(denominator, button);
        }
        private void setZoomDenominator(int denominator) {
            JToggleButton button = zoomButtons.get(denominator);
            if (button != null) button.setSelected(true);
            canvas.setZoomDenominator(denominator);
        }
        void applyViewState(int denominator, double centerX, double centerY) {
            JToggleButton button = zoomButtons.get(denominator);
            if (button != null) button.setSelected(true);
            canvas.applyViewState(denominator, centerX, centerY);
        }
        void setTitle(String value) { title.setText(value); }
        void setImage(BufferedImage image, String text) {
            canvas.setImage(image);
            message.setText(text == null ? " " : text);
        }
        int getZoomDenominator() { return canvas.getZoomDenominator(); }
        JToggleButton getZoomButton(int denominator) { return zoomButtons.get(denominator); }
    }

    private static final class ImageCanvas extends JPanel {
        private BufferedImage image;
        // 0 means fit-to-panel; otherwise the preview is shown at 1/denominator scale.
        private int zoomDenominator;
        // The image point at the centre of the viewport, normalized to the image dimensions.
        private double centerX = 0.5, centerY = 0.5;
        private java.awt.Point dragOrigin;
        private double dragCenterX, dragCenterY;
        private Runnable viewChangeListener;

        ImageCanvas() {
            setOpaque(true);
            setBackground(new Color(31, 34, 38));
            setPreferredSize(new Dimension(440, 260));
            setMinimumSize(new Dimension(180, 110));
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            java.awt.event.MouseAdapter pan = new java.awt.event.MouseAdapter() {
                public void mousePressed(java.awt.event.MouseEvent e) {
                    if (image == null || !isZoomedBeyondFit()) return;
                    dragOrigin = e.getPoint();
                    dragCenterX = centerX;
                    dragCenterY = centerY;
                }
                public void mouseDragged(java.awt.event.MouseEvent e) {
                    if (dragOrigin == null) return;
                    double scale = displayScale();
                    centerX = dragCenterX - (e.getX() - dragOrigin.x) / (image.getWidth() * scale);
                    centerY = dragCenterY - (e.getY() - dragOrigin.y) / (image.getHeight() * scale);
                    clampCenter();
                    repaint();
                    notifyViewChangeListener();
                }
                public void mouseReleased(java.awt.event.MouseEvent e) { dragOrigin = null; }
            };
            addMouseListener(pan);
            addMouseMotionListener(pan);
            addComponentListener(new java.awt.event.ComponentAdapter() {
                public void componentResized(java.awt.event.ComponentEvent e) {
                    clampCenter();
                    notifyViewChangeListener();
                }
            });
        }
        void setViewChangeListener(Runnable listener) { viewChangeListener = listener; }
        private void notifyViewChangeListener() {
            if (viewChangeListener != null) viewChangeListener.run();
        }
        void setImage(BufferedImage value) {
            image = value;
            centerX = centerY = 0.5;
            repaint();
            notifyViewChangeListener();
        }
        void setZoomDenominator(int denominator) {
            validateZoomDenominator(denominator);
            zoomDenominator = denominator;
            centerX = centerY = 0.5;
            repaint();
            notifyViewChangeListener();
        }
        void applyViewState(int denominator, double nextCenterX, double nextCenterY) {
            validateZoomDenominator(denominator);
            zoomDenominator = denominator;
            centerX = nextCenterX;
            centerY = nextCenterY;
            clampCenter();
            repaint();
        }
        private void validateZoomDenominator(int denominator) {
            if (denominator != 0 && denominator != 1 && denominator != 2 && denominator != 4)
                throw new IllegalArgumentException("Zoom must be Fit, 1:1, 1:2 or 1:4");
        }
        int getZoomDenominator() { return zoomDenominator; }
        double getCenterX() { return centerX; }
        double getCenterY() { return centerY; }
        private double fitScale() {
            if (image == null || getWidth() <= 0 || getHeight() <= 0) return 1.0;
            return Math.min(getWidth() / (double) image.getWidth(), getHeight() / (double) image.getHeight());
        }
        private double displayScale() { return displayScale(zoomDenominator); }
        private double displayScale(int denominator) {
            return denominator == 0 ? fitScale() : 1.0 / denominator;
        }
        private boolean isZoomedBeyondFit() {
            return image != null && displayScale() > fitScale() + 0.0001;
        }
        private void clampCenter() {
            if (image == null) {
                centerX = centerY = 0.5;
                return;
            }
            double scale = displayScale();
            double displayedWidth = image.getWidth() * scale;
            double displayedHeight = image.getHeight() * scale;
            double halfVisibleX = getWidth() >= displayedWidth ? 0.0 : getWidth() / displayedWidth / 2.0;
            double halfVisibleY = getHeight() >= displayedHeight ? 0.0 : getHeight() / displayedHeight / 2.0;
            centerX = Math.max(halfVisibleX, Math.min(1.0 - halfVisibleX, centerX));
            centerY = Math.max(halfVisibleY, Math.min(1.0 - halfVisibleY, centerY));
        }
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (image == null) return;
                clampCenter();
                double scale = displayScale();
                int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
                int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
                int x = (getWidth() - width) / 2 + (int) Math.round((0.5 - centerX) * width);
                int y = (getHeight() - height) / 2 + (int) Math.round((0.5 - centerY) * height);
                g.drawImage(image, x, y, width, height, null);
            } finally { g.dispose(); }
        }
    }

    private void addButton(JPanel panel, String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(e -> action.run());
        panel.add(button);
        controls.add(button);
    }

    private void updateFilms() {
        FilmStock selectedFilm = (FilmStock) batchFilm.getSelectedItem();
        batchFilm.removeAllItems();
        for (FilmStock film : films) batchFilm.addItem(film);
        if (selectedFilm != null) {
            for (FilmStock film : films) {
                if (film.id.equals(selectedFilm.id)) {
                    batchFilm.setSelectedItem(film);
                    break;
                }
            }
        }
        batchFilm.setRenderer(new FilmRenderer());
        JComboBox<FilmStock> editor = new JComboBox<>(films.toArray(new FilmStock[0]));
        editor.setRenderer(new FilmRenderer());
        TableColumn column = table.getColumnModel().getColumn(1);
        column.setCellEditor(new DefaultCellEditor(editor));
        column.setCellRenderer((t, value, selected, focused, row, col) -> {
            JLabel label = new JLabel(value instanceof FilmStock ? ((FilmStock) value).name : "");
            label.setOpaque(true);
            label.setBackground(selected ? t.getSelectionBackground() : t.getBackground());
            label.setForeground(selected ? t.getSelectionForeground() : t.getForeground());
            return label;
        });
        for (Row row : rows) {
            FilmStock replacement = null;
            for (FilmStock film : films) if (film.id.equals(row.film.id)) replacement = film;
            if (replacement != null) row.film = replacement;
            else row.setFilm(films.get(0));
        }
        model.fireTableDataChanged();
        refreshPreview();
    }

    private static final class FilmRenderer extends DefaultListCellRenderer {
        public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            return super.getListCellRendererComponent(list, value instanceof FilmStock ? ((FilmStock) value).name : value, index, selected, focus);
        }
    }
    static SystemFileChooser createPhotoChooser() {
        SystemFileChooser chooser = new SystemFileChooser();
        chooser.setDialogTitle("Select photos");
        chooser.setMultiSelectionEnabled(true);
        SystemFileChooser.FileNameExtensionFilter photos =
            new SystemFileChooser.FileNameExtensionFilter("Photos (JPEG and RAW)",
                "jpg", "jpeg", "arw", "dng", "nef", "cr2", "raf");
        chooser.addChoosableFileFilter(photos);
        chooser.setFileFilter(photos);
        return chooser;
    }

    private void choosePhotos() {
        // On Windows 10+, FlatLaf uses the native Explorer-style Open dialog.
        // Users can switch to the Windows thumbnail or Preview pane views there.
        SystemFileChooser chooser = createPhotoChooser();
        if (chooser.showOpenDialog(this) == SystemFileChooser.APPROVE_OPTION) {
            File[] selected = chooser.getSelectedFiles();
            if (selected.length > 0) addFiles(java.util.Arrays.asList(selected));
        }
    }
    private void addFiles(List<File> files) {
        int rejected = 0, added = 0;
        for (File file : files) {
            Path path = file.toPath().toAbsolutePath().normalize();
            if (!Files.isRegularFile(path) || !Processor.accepts(path)) { rejected++; continue; }
            boolean present = false;
            for (Row row : rows) if (row.path.equals(path)) { present = true; break; }
            if (!present) { rows.add(new Row(path, (FilmStock) batchFilm.getSelectedItem(), batchWhiteBalance.isSelected())); added++; }
        }
        model.fireTableDataChanged();
        if (added > 0 && table.getSelectedRow() < 0 && table.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
        }
        status.setText("Added " + added + " photo(s)." + (rejected > 0 ? " Unsupported or non-file items: " + rejected : ""));
        refreshPreview();
    }
    private void removeSelected() {
        int[] selected = table.getSelectedRows();
        for (int i = selected.length - 1; i >= 0; i--) rows.remove(table.convertRowIndexToModel(selected[i]));
        model.fireTableDataChanged();
        if (table.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
        else refreshPreview();
    }
    private void chooseOutput() {
        JFileChooser chooser = new JFileChooser(output.getText());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) output.setText(chooser.getSelectedFile().getAbsolutePath());
    }
    private void chooseProfiles() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path folder = chooser.getSelectedFile().toPath();
        try {
            List<FilmStock> loaded = Profiles.load(folder);
            films = loaded;
            prefs.put("profiles", folder.toString());
            updateFilms();
            status.setText("Loaded films from " + folder);
        } catch (IOException | IllegalArgumentException e) { showError("Could not load film profiles", e); }
    }
    private void chooseDecoder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("dcraw executable", "exe"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            decoder = chooser.getSelectedFile().toPath().toAbsolutePath();
            prefs.put("decoder", decoder.toString());
            status.setText("RAW decoder: " + decoder);
        }
    }
    private void editSettings() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        int[] selected = table.getSelectedRows();
        if (selected.length == 0) {
            JOptionPane.showMessageDialog(this, "Select one or more photos first.");
            return;
        }
        Row first = rows.get(table.convertRowIndexToModel(selected[0]));
        for (int index : selected) {
            if (!rows.get(table.convertRowIndexToModel(index)).film.id.equals(first.film.id)) {
                JOptionPane.showMessageDialog(this, "Choose photos using the same film to edit their settings together.");
                return;
            }
        }
        int[] values = FilmSettings.values(first.settings);
        JSlider[] sliders = new JSlider[values.length];
        JPanel panel = new JPanel(new GridLayout(values.length + 2, 1, 0, 3));
        panel.add(new JLabel("Changes apply to all selected photos. Starting values are from the first."));
        for (int i = 0; i < values.length; i++) {
            JPanel line = new JPanel(new BorderLayout(8, 0));
            JSlider slider = new JSlider(0, 100, values[i]);
            JLabel label = new JLabel(FilmSettings.LABELS[i] + ": " + values[i]);
            final int index = i;
            slider.addChangeListener(e -> label.setText(FilmSettings.LABELS[index] + ": " + slider.getValue()));
            line.add(label, BorderLayout.WEST);
            line.add(slider, BorderLayout.CENTER);
            sliders[i] = slider;
            panel.add(line);
        }
        JButton defaults = new JButton("Reset to film defaults");
        defaults.addActionListener(e -> {
            int[] initial = FilmSettings.values(DevelopSettings.forStock(first.film));
            for (int i = 0; i < sliders.length; i++) sliders[i].setValue(initial[i]);
        });
        panel.add(defaults);
        if (JOptionPane.showConfirmDialog(this, panel, first.film.name + " film settings",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            for (int i = 0; i < sliders.length; i++) values[i] = sliders[i].getValue();
            for (int index : selected) rows.get(table.convertRowIndexToModel(index)).settings = FilmSettings.from(values);
            model.fireTableDataChanged();
        }
    }
    private void start() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        previewGeneration++;
        cancelPreview();
        if (rows.isEmpty()) { JOptionPane.showMessageDialog(this, "Add at least one photo."); return; }
        final Path folder;
        try {
            folder = Paths.get(output.getText()).toAbsolutePath().normalize();
            if (!Files.isDirectory(folder)) throw new IOException("Choose an existing output folder.");
        } catch (RuntimeException | IOException e) { showError("Invalid output folder", e); return; }
        prefs.put("output", folder.toString());
        final List<Row> jobs = new ArrayList<>();
        for (Row row : rows) jobs.add(new Row(row.path, row.film, row.settings, row.autoWhiteBalance));
        for (JComponent control : controls) control.setEnabled(false);
        progress.setMinimum(0); progress.setMaximum(jobs.size()); progress.setValue(0);
        new SwingWorker<List<String>, String>() {
            protected List<String> doInBackground() {
                List<String> failures = new ArrayList<>();
                int done = 0;
                for (Row job : jobs) {
                    publish("Developing " + job.path.getFileName() + " with " + job.film.name);
                    try { Processor.develop(job.path, job.film, job.settings, folder, decoder, job.autoWhiteBalance); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        failures.add(job.path.getFileName() + ": interrupted; remaining photos were not processed");
                        break;
                    }
                    catch (Exception e) { failures.add(job.path.getFileName() + ": " + e.getMessage()); }
                    catch (OutOfMemoryError e) { failures.add(job.path.getFileName() + ": not enough memory; remaining photos were not processed"); break; }
                    setProgress(++done * 100 / jobs.size());
                    final int completed = done;
                    SwingUtilities.invokeLater(() -> progress.setValue(completed));
                }
                return failures;
            }
            protected void process(List<String> updates) { status.setText(updates.get(updates.size() - 1)); }
            protected void done() {
                for (JComponent control : controls) control.setEnabled(true);
                try {
                    List<String> failures = get();
                    status.setText(failures.isEmpty() ? "Finished. Saved to " + folder : "Finished with " + failures.size() + " error(s).");
                    if (!failures.isEmpty()) JOptionPane.showMessageDialog(DarkroomDesktop.this,
                        String.join("\n", failures), "Development errors", JOptionPane.ERROR_MESSAGE);
                } catch (Exception e) { showError("Batch failed", e); }
            }
        }.execute();
    }
    private void showError(String title, Exception e) {
        JOptionPane.showMessageDialog(this, e.getMessage(), title, JOptionPane.ERROR_MESSAGE);
    }
    private final class Model extends AbstractTableModel {
        public int getRowCount() { return rows.size(); }
        public int getColumnCount() { return 4; }
        public String getColumnName(int col) {
            return col == 0 ? "Photo" : col == 1 ? "Film (click to change)" : col == 2 ? "Settings" : "Auto white balance";
        }
        public Class<?> getColumnClass(int col) { return col == 3 ? Boolean.class : Object.class; }
        public Object getValueAt(int row, int col) {
            Row item = rows.get(row);
            return col == 0 ? item.path.toString() : col == 1 ? item.film : col == 3 ? item.autoWhiteBalance :
                java.util.Arrays.equals(FilmSettings.values(item.settings), FilmSettings.values(DevelopSettings.forStock(item.film))) ? "Default" : "Custom";
        }
        public boolean isCellEditable(int row, int col) { return col == 1 || col == 3; }
        public void setValueAt(Object value, int row, int col) {
            if (col == 1 && value instanceof FilmStock) rows.get(row).setFilm((FilmStock) value);
            else if (col == 3 && value instanceof Boolean) rows.get(row).autoWhiteBalance = (Boolean) value;
            else return;
            fireTableRowsUpdated(row, row);
            SwingUtilities.invokeLater(() -> refreshPreview());
        }
    }
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); new DarkroomDesktop().setVisible(true); }
            catch (Exception e) { JOptionPane.showMessageDialog(null, e.toString(), "Darkroom could not start", JOptionPane.ERROR_MESSAGE); }
        });
    }
}
