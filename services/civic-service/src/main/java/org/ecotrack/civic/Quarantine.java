package org.ecotrack.civic;

import static org.ecotrack.civic.Store.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;

@Component
class Quarantine implements ApplicationRunner {

  private final Path dir;
  private final Store store;

  Quarantine(@Value("${CIVIC_QUARANTINE:./target/civic-quarantine}") Path dir, Store store) {
    this.dir = dir;
    this.store = store;
  }

  String put(byte[] data) {
    try {
      if (dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
        Files.createDirectories(
          dir,
          PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        );
      } else {
        // The Windows launcher provisions an owner-only NTFS directory before startup.
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ||
            !Files.getFileStore(dir).supportsFileAttributeView("acl")) {
          throw new IOException("Private local directory required");
        }
      }
      Path file = Files.createTempFile(dir, "image-", ".private");
      if (TransactionSynchronizationManager.isSynchronizationActive()) {
        TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
              if (status == STATUS_ROLLED_BACK) try {
                Files.deleteIfExists(file);
              } catch (IOException failure) {
                org.slf4j.LoggerFactory.getLogger(Quarantine.class).warn(
                  "Orphan quarantine cleanup needed"
                );
              }
            }
          }
        );
      }
      Files.write(file, data);
      return file.getFileName().toString();
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  // Preserve fixtures created during the initial local schema verification.
  @Override
  public void run(ApplicationArguments args) {
    for (var id : store.db.queryForList("SELECT id FROM evidence WHERE object_key IS NULL", byte[].class)) {
      byte[] bytes = store.db.queryForObject(
        "SELECT quarantine FROM evidence WHERE id=?",
        byte[].class,
        id
      );
      String key = put(bytes);
      state(
        store.db.update(
          "UPDATE evidence SET object_key=?,quarantine=NULL WHERE id=? AND digest=? AND object_key IS NULL",
          key,
          id,
          digest(bytes)
        ) == 1
      );
    }
  }
}
