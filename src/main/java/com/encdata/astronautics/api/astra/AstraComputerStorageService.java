package com.encdata.astronautics.api.astra;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public final class AstraComputerStorageService {
    private static final String HOME_DIRECTORY = "/home/operator";
    public static final long MAX_FILE_SIZE_BYTES = 1_048_576L;
    public static final long MAX_COMPUTER_SIZE_BYTES = 10_485_760L;
    private final int computerId;
    private final Path root;
    private final Path home;
    private final Path terminalData;
    private Long cachedUsedBytes;

    public AstraComputerStorageService(ServerLevel level, int computerId) {
        if (computerId <= 0) throw new IllegalArgumentException("computer id must be positive");
        this.computerId = computerId;
        root = level.getServer().getWorldPath(LevelResource.ROOT)
                .resolve("ASTRAC").resolve(Integer.toString(computerId)).toAbsolutePath().normalize();
        home = root.resolve("home").resolve("operator");
        terminalData = root.getParent().resolve(computerId + ".AstroTerminalData");
    }

    public synchronized void initialize() throws IOException {
        Path computerRootParent = root.getParent();
        if (Files.isSymbolicLink(computerRootParent)) {
            throw new IOException("symbolic links are not supported");
        }
        Files.createDirectories(computerRootParent);
        if (Files.isSymbolicLink(root)) throw new IOException("symbolic links are not supported");
        Files.createDirectories(root);
        validate(home);
        Files.createDirectories(home);
        validate(root.resolve(".config"));
        Files.createDirectories(root.resolve(".config"));
        validate(root.resolve("logs"));
        Files.createDirectories(root.resolve("logs"));
        refreshUsedBytes();
    }

    public int computerId() {
        return computerId;
    }

    public Optional<CompoundTag> readTerminalData() throws IOException {
        validateTerminalDataPath();
        if (!Files.exists(terminalData, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        return Optional.of(NbtIo.readCompressed(terminalData, NbtAccounter.create(4_194_304L)));
    }

    public synchronized void writeTerminalData(CompoundTag data) throws IOException {
        Path parent = terminalData.getParent();
        if (Files.isSymbolicLink(parent)) throw new IOException("symbolic links are not supported");
        Files.createDirectories(parent);
        validateTerminalDataPath();
        Path temporary = Files.createTempFile(parent, computerId + ".", ".tmp");
        try {
            NbtIo.writeCompressed(data, temporary);
            ensureComputerCapacity(terminalData, Files.size(temporary));
            long previousSize = Files.isRegularFile(terminalData, LinkOption.NOFOLLOW_LINKS)
                    ? Files.size(terminalData) : 0L;
            Files.move(temporary, terminalData, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            recordSizeChange(previousSize, Files.size(terminalData));
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public String homeDirectory() {
        return displayPath(home);
    }

    public String normalizePath(String pathText, String workingDirectory) throws IOException {
        return displayPath(resolve(pathText, workingDirectory));
    }

    public boolean isDirectory(String pathText, String workingDirectory) throws IOException {
        return Files.isDirectory(resolve(pathText, workingDirectory));
    }

    public boolean isRegularFile(String pathText, String workingDirectory) throws IOException {
        return Files.isRegularFile(resolve(pathText, workingDirectory));
    }

    public boolean exists(String pathText, String workingDirectory) throws IOException {
        return Files.exists(resolve(pathText, workingDirectory), LinkOption.NOFOLLOW_LINKS);
    }

    public long size(String pathText, String workingDirectory) throws IOException {
        return Files.size(resolve(pathText, workingDirectory));
    }

    public synchronized long usedBytes() throws IOException {
        if (cachedUsedBytes == null) refreshUsedBytes();
        return cachedUsedBytes;
    }

    public synchronized StorageUsage usage() throws IOException {
        return refreshUsedBytes();
    }

    private StorageUsage refreshUsedBytes() throws IOException {
        long usedBytes = 0L;
        long fileCount = 0L;
        try (Stream<Path> paths = Files.walk(root)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                if (Files.isSymbolicLink(path)) throw new IOException("symbolic links are not supported");
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    usedBytes += Files.size(path);
                    fileCount++;
                }
            }
        }
        validateTerminalDataPath();
        if (Files.isRegularFile(terminalData, LinkOption.NOFOLLOW_LINKS)) {
            usedBytes += Files.size(terminalData);
            fileCount++;
        }
        cachedUsedBytes = usedBytes;
        return new StorageUsage(usedBytes, fileCount);
    }

    public List<Entry> list(String pathText, String workingDirectory) throws IOException {
        Path directory = resolve(pathText, workingDirectory);
        if (!Files.isDirectory(directory)) throw new IOException("not a directory: " + pathText);
        List<Entry> entries = new ArrayList<>();
        try (var paths = Files.list(directory)) {
            paths.forEach(path -> entries.add(new Entry(path.getFileName().toString(), Files.isDirectory(path))));
        }
        return List.copyOf(entries);
    }

    public List<String> completePath(String pathText, String workingDirectory,
                                     boolean directoriesOnly, String requiredSuffix) throws IOException {
        int separator = pathText.lastIndexOf('/');
        String parentText = separator < 0 ? "." : pathText.substring(0, separator + 1);
        String namePrefix = separator < 0 ? pathText : pathText.substring(separator + 1);
        Path directory = resolve(parentText, workingDirectory);
        if (!Files.isDirectory(directory)) return List.of();
        try (Stream<Path> paths = Files.list(directory)) {
            return paths.filter(path -> !Files.isSymbolicLink(path))
                    .filter(path -> Files.isDirectory(path) || !directoriesOnly)
                    .filter(path -> path.getFileName().toString().startsWith(namePrefix))
                    .filter(path -> requiredSuffix == null || Files.isDirectory(path)
                            || path.getFileName().toString().endsWith(requiredSuffix))
                    .limit(64)
                    .map(path -> parentText + path.getFileName()
                            + (Files.isDirectory(path) ? "/" : ""))
                    .toList();
        }
    }

    public String readText(String pathText, String workingDirectory) throws IOException {
        Path path = resolve(pathText, workingDirectory);
        if (!Files.isRegularFile(path)) throw new IOException("not a file: " + pathText);
        rejectOversized(path);
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    public synchronized void writeText(String pathText, String workingDirectory, String content, boolean append)
            throws IOException {
        Path path = resolve(pathText, workingDirectory);
        long existingSize = Files.exists(path) ? Files.size(path) : 0L;
        long addedSize = content.getBytes(StandardCharsets.UTF_8).length;
        long newFileSize = (append ? existingSize : 0L) + addedSize;
        if (newFileSize > MAX_FILE_SIZE_BYTES) {
            throw new IOException("file is larger than 1 MiB");
        }
        ensureComputerCapacity(path, newFileSize);
        if (append) {
            Files.writeString(path, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } else {
            Files.writeString(path, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        }
        recordSizeChange(existingSize, Files.size(path));
    }

    public void makeDirectory(String pathText, String workingDirectory, boolean parents) throws IOException {
        Path path = resolve(pathText, workingDirectory);
        if (isProtectedDirectory(path)) {
            if (parents) return;
            throw new IOException("directory already exists: " + pathText);
        }
        if (parents) Files.createDirectories(path);
        else Files.createDirectory(path);
    }

    public void touch(String pathText, String workingDirectory) throws IOException {
        Path path = resolve(pathText, workingDirectory);
        if (Files.exists(path)) {
            if (Files.isDirectory(path)) throw new IOException("is a directory: " + pathText);
            return;
        }
        Files.createFile(path);
    }

    public synchronized void copyFile(String sourceText, String destinationText, String workingDirectory)
            throws IOException {
        Path source = resolve(sourceText, workingDirectory);
        if (!Files.isRegularFile(source)) throw new IOException("source is not a file");
        rejectOversized(source);
        Path destination = destinationPath(resolve(destinationText, workingDirectory), source);
        validate(destination);
        long previousSize = Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)
                ? Files.size(destination) : 0L;
        ensureComputerCapacity(destination, Files.size(source));
        Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
        recordSizeChange(previousSize, Files.size(destination));
    }

    public synchronized void move(String sourceText, String destinationText, String workingDirectory)
            throws IOException {
        Path source = resolve(sourceText, workingDirectory);
        if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("source does not exist");
        if (isProtectedDirectory(source)) throw new IOException("refusing to move a protected directory");
        Path destination = destinationPath(resolve(destinationText, workingDirectory), source);
        Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        cachedUsedBytes = null;
    }

    public synchronized void remove(String pathText, String workingDirectory) throws IOException {
        Path path = resolve(pathText, workingDirectory);
        if (isProtectedDirectory(path)) throw new IOException("refusing to remove a protected directory");
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("no such file or directory: " + pathText);
        }
        Files.delete(path);
        cachedUsedBytes = null;
    }

    public static String promptPrefix(String workingDirectory) {
        if (workingDirectory.equals(HOME_DIRECTORY)) workingDirectory = "~";
        else if (workingDirectory.startsWith(HOME_DIRECTORY + "/")) {
            workingDirectory = "~" + workingDirectory.substring(HOME_DIRECTORY.length());
        }
        return workingDirectory + " $ ";
    }

    private String displayPath(Path path) {
        Path relative = root.relativize(path);
        String pathText = relative.toString().replace('\\', '/');
        return pathText.isEmpty() ? "/" : "/" + pathText;
    }

    private Path resolve(String pathText, String workingDirectory) throws IOException {
        Path base = resolveVirtualPath(workingDirectory);
        Path path;
        if (pathText.equals("~")) {
            path = home;
        } else if (pathText.startsWith("~/")) {
            path = home.resolve(pathText.substring(2));
        } else if (pathText.startsWith("/")) {
            path = root.resolve(pathText.substring(1));
        } else {
            path = base.resolve(pathText);
        }
        return validate(path);
    }

    private Path resolveVirtualPath(String pathText) throws IOException {
        if (!pathText.startsWith("/")) throw new IOException("working directory must be absolute");
        return validate(root.resolve(pathText.substring(1)));
    }

    private Path validate(Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(root)) throw new IOException("path is outside this computer");
        if (Files.isSymbolicLink(root)) throw new IOException("symbolic links are not supported");

        Path current = root;
        for (Path part : root.relativize(normalized)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw new IOException("symbolic links are not supported");
        }
        return normalized;
    }

    private void validateTerminalDataPath() throws IOException {
        if (Files.isSymbolicLink(terminalData.getParent()) || Files.isSymbolicLink(terminalData)) {
            throw new IOException("symbolic links are not supported");
        }
    }

    private boolean isProtectedDirectory(Path path) {
        return root.equals(path) || root.resolve("home").equals(path) || home.equals(path);
    }

    private static Path destinationPath(Path destination, Path source) {
        return Files.isDirectory(destination) ? destination.resolve(source.getFileName()) : destination;
    }

    private static void rejectOversized(Path path) throws IOException {
        if (Files.size(path) > MAX_FILE_SIZE_BYTES) throw new IOException("file is larger than 1 MiB");
    }

    private void ensureComputerCapacity(Path destination, long replacementSize) throws IOException {
        if (cachedUsedBytes == null) refreshUsedBytes();
        long usedBytes = cachedUsedBytes;
        if (Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)) {
            usedBytes -= Files.size(destination);
        }
        if (usedBytes + replacementSize > MAX_COMPUTER_SIZE_BYTES) {
            throw new IOException("computer storage is full (10 MiB limit)");
        }
    }

    private void recordSizeChange(long previousSize, long nextSize) {
        if (cachedUsedBytes != null) cachedUsedBytes += nextSize - previousSize;
    }

    public record Entry(String name, boolean directory) {
        public boolean hidden() {
            return name.startsWith(".");
        }
    }

    public record StorageUsage(long usedBytes, long fileCount) {}
}
