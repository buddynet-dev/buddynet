package com.amazon.aws.tray_app.source.file.local.picker;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.swing.JFrame;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;

@Component
public class SwingLocalFilePicker implements LocalFilePicker {

    @Override
    public Path pickCsvFile() {
        Path[] selectedPath = new Path[1];
        RuntimeException[] failure = new RuntimeException[1];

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
                        failure[0] = new ResponseStatusException(HttpStatus.BAD_REQUEST, "No file selected");
                        return;
                    }

                    selectedPath[0] = chooser.getSelectedFile().toPath();
                } finally {
                    parent.dispose();
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "File selection interrupted", e);
        } catch (InvocationTargetException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "File selection failed", e.getCause());
        }

        if (failure[0] != null) {
            throw failure[0];
        }
        return selectedPath[0];
    }
}
