/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import org.darkroom.FilmStock;
import org.darkroom.DevelopSettings;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;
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
        });
        addButton(top, "Film settings", this::editSettings);
        batchWhiteBalance.setToolTipText("Apply automatic white balance to all photos and newly added photos");
        batchWhiteBalance.addActionListener(e -> {
            if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
            for (Row row : rows) row.autoWhiteBalance = batchWhiteBalance.isSelected();
            model.fireTableDataChanged();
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
        JScrollPane pane = new JScrollPane(table);
        pane.setTransferHandler(drop);
        add(pane, BorderLayout.CENTER);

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
    }

    private static final class FilmRenderer extends DefaultListCellRenderer {
        public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            return super.getListCellRendererComponent(list, value instanceof FilmStock ? ((FilmStock) value).name : value, index, selected, focus);
        }
    }
    private void choosePhotos() {
        JFileChooser chooser = new JFileChooser();
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Photos (JPEG and RAW)", "jpg", "jpeg", "arw", "dng", "nef", "cr2", "raf"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) addFiles(java.util.Arrays.asList(chooser.getSelectedFiles()));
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
        status.setText("Added " + added + " photo(s)." + (rejected > 0 ? " Unsupported or non-file items: " + rejected : ""));
    }
    private void removeSelected() {
        int[] selected = table.getSelectedRows();
        for (int i = selected.length - 1; i >= 0; i--) rows.remove(table.convertRowIndexToModel(selected[i]));
        model.fireTableDataChanged();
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
        }
    }
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); new DarkroomDesktop().setVisible(true); }
            catch (Exception e) { JOptionPane.showMessageDialog(null, e.toString(), "Darkroom could not start", JOptionPane.ERROR_MESSAGE); }
        });
    }
}
