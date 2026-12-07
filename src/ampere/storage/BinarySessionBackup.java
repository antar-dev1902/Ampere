package ampere.storage;

import ampere.session.Receipt;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saves and loads a local binary backup of receipts using ObjectOutputStream and ObjectInputStream.
 */
public class BinarySessionBackup {

    private static final String FORMAT_HEADER = "AMPERE-BIN";
    private static final int FORMAT_VERSION = 1;

    private final Path file;

    public BinarySessionBackup(Path file) {
        if (file == null) {
            throw new IllegalArgumentException("Backup file path is required.");
        }
        this.file = file;
    }

    // Saves receipts to a temp file first, then safely replaces the backup file
    public void save(List<Receipt> receipts) throws IOException {
        if (receipts == null) {
            throw new IllegalArgumentException("Receipts list must not be null.");
        }

        List<Receipt> copy = new ArrayList<>(receipts);
        Path folder = file.toAbsolutePath().getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }

        Path tempFile = Files.createTempFile(folder, "backup-", ".tmp");
        try {
            try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(tempFile))) {
                out.writeUTF(FORMAT_HEADER);
                out.writeInt(FORMAT_VERSION);
                out.writeInt(copy.size());
                for (Receipt receipt : copy) {
                    out.writeObject(receipt);
                }
            }
            CsvSessionStore.replaceFile(tempFile, file);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    // Reads all saved Receipt objects from the binary backup file
    public List<Receipt> load() throws IOException {
        if (!Files.exists(file)) {
            throw new IOException("Backup file does not exist: " + file);
        }

        List<Receipt> loaded = new ArrayList<>();
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(file))) {
            String header = in.readUTF();
            int version = in.readInt();
            if (!FORMAT_HEADER.equals(header) || version != FORMAT_VERSION) {
                throw new IOException("Invalid backup format.");
            }

            int count = in.readInt();
            if (count < 0) {
                throw new IOException("Invalid receipt count in backup.");
            }

            for (int i = 0; i < count; i++) {
                Object obj = in.readObject();
                if (!(obj instanceof Receipt)) {
                    throw new IOException("Invalid object found in backup file.");
                }
                Receipt receipt = (Receipt) obj;
                loaded.add(receipt);
            }
        } catch (ClassNotFoundException e) {
            throw new IOException("Could not read Receipt class from backup.", e);
        }

        return Collections.unmodifiableList(loaded);
    }
}
