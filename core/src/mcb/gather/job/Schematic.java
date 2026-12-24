package mcb.gather.job;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The file a job builds: its name, the SHA-256 of its content, and the name of a private copy beside the job file, so
 * that editing or deleting the player's file can't change a running job.
 */
public record Schematic(String name, String sha256, String copy) {
    /** Copies {@code file} into {@code dir} (once per content) and says what it is. */
    public static Schematic keep(Path file, Path dir) throws IOException {
        byte[] content = Files.readAllBytes(file);
        String name = file.getFileName().toString(), hash = hash(content);
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot);
        Schematic s = new Schematic(name, hash, hash + (ext.matches("\\.[A-Za-z0-9]{1,16}") ? ext : ""));
        if (!s.intact(dir)) {
            Files.createDirectories(dir);
            try { RecordFile.replace(dir.resolve(s.copy), content); }
            catch (IOException e) { if (!s.intact(dir)) throw e; }   // (another client kept the same file at the same moment)
        }
        return s;
    }

    /** Whether the copy in {@code dir} is there with the content the job began with. */
    public boolean intact(Path dir) throws IOException {
        Path p;
        try { p = dir.resolve(copy); } catch (InvalidPathException e) { return false; }
        return Files.isRegularFile(p) && hash(Files.readAllBytes(p)).equals(sha256);
    }

    static String hash(byte[] content) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
