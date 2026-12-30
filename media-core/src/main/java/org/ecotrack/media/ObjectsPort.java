package org.ecotrack.media;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

interface ObjectsPort {
  int MAX = 10 * 1024 * 1024;
  void put(String key, byte[] data) throws IOException;
  byte[] get(String key) throws IOException;
  void delete(String key) throws IOException;

  static byte[] bounded(InputStream in) throws IOException {
    try (in) {
      var bytes = in.readNBytes(MAX + 1);
      if (bytes.length == 0 || bytes.length > MAX) throw new IOException();
      return bytes;
    }
  }

  static String checked(String key) throws IOException {
    if (!key.matches("[a-f0-9-]{36}[.]private")) throw new IOException();
    return key;
  }
}

final class Disk implements ObjectsPort {

  final Path root;

  Disk(Path path) {
    root = path.toAbsolutePath().normalize();
  }

  Path safe(String key) throws IOException {
    if (
      !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) ||
      !root.toRealPath().equals(root)
    ) throw new IOException();
    if (root.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      if (
        Files.getPosixFilePermissions(root)
          .stream()
          .anyMatch(p -> !p.name().startsWith("OWNER_"))
      ) throw new IOException();
    } else if (
      !Files.getFileStore(root).supportsFileAttributeView("acl")
    ) throw new IOException();
    var path = root.resolve(key);
    if (
      !path.getParent().equals(root) || Files.isSymbolicLink(path)
    ) throw new IOException();
    return path;
  }

  public void put(String key, byte[] data) throws IOException {
    if (
      root.getFileSystem().supportedFileAttributeViews().contains("posix")
    ) Files.createDirectories(
      root,
      PosixFilePermissions.asFileAttribute(
        PosixFilePermissions.fromString("rwx------")
      )
    );
    var target = safe(ObjectsPort.checked(key));
    try (
      var out = Files.newOutputStream(
        target,
        StandardOpenOption.CREATE_NEW,
        StandardOpenOption.WRITE
      )
    ) {
      out.write(data);
    }
  }

  public byte[] get(String key) throws IOException {
    if (
      !key.matches("(image-[0-9]+[.]private|preview-[0-9]+[.]png)")
    ) ObjectsPort.checked(key);
    Path file = safe(key);
    if (
      !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
    ) throw new IOException();
    return ObjectsPort.bounded(
      Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)
    );
  }

  public void delete(String key) throws IOException {
    ObjectsPort.checked(key);
    if (Files.notExists(root)) return;
    Files.deleteIfExists(safe(key));
  }
}
