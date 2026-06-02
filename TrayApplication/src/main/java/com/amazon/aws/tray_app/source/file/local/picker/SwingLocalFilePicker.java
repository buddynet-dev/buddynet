package com.amazon.aws.tray_app.source.file.local.picker;

import org.springframework.stereotype.Component;

import javax.swing.JFrame;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Swing-backed file picker used by the local desktop tray application.
 */
@Component
public class SwingLocalFilePicker implements LocalFilePicker {

    @Override
    public Optional<Path> pickCsvFile() {
        Path[] selectedPath = new Path[1];

        try {
            SwingUtilities.invokeAndWait(() -> {
                JFrame parent = new JFrame();
                parent.setAlwaysOnTop(true);
                parent.setUndecorated(true);
                parent.setLocationRelativeTo(null);
                parent.setVisible(true);
                parent.toFront();
                parent.requestFocus();

                JFileChooser chooser = new JFileChooser();
                chooser.setDialogTitle("Select local CSV file");
                chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
                chooser.setFileFilter(new FileNameExtensionFilter("CSV files", "csv"));

                try {
                    int result = chooser.showOpenDialog(parent);
                    if (result != JFileChooser.APPROVE_OPTION) {
                        return;
                    }

                    selectedPath[0] = chooser.getSelectedFile().toPath();
                } finally {
                    parent.dispose();
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("File selection interrupted", e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("File selection failed", e.getCause());
        }

        return Optional.ofNullable(selectedPath[0]);
    }
}
