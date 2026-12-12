package org.hammer.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that repository-local Markdown links and images resolve from their declaring document.
 */
class DocumentationLinkTest {

  private static final Pattern MARKDOWN_TARGET = Pattern.compile("!?\\[[^]\\n]*]\\(([^)\\n]+)\\)");
  private static final Set<String> IGNORED_DIRECTORIES = Set.of("target", "node_modules", ".git");

  @Test
  void localDocumentationTargetsExist() throws IOException {
    Path root = repositoryRoot();
    List<String> failures = new ArrayList<>();

    for (Path document : markdownDocuments(root)) {
      String content = Files.readString(document, StandardCharsets.UTF_8);
      Matcher matcher = MARKDOWN_TARGET.matcher(content);
      while (matcher.find()) {
        String rawTarget = matcher.group(1).trim();
        String target = normalizedLocalTarget(rawTarget);
        if (target == null) {
          continue;
        }
        Path resolved = document.getParent().resolve(target).normalize();
        if (!resolved.startsWith(root) || !Files.exists(resolved)) {
          failures.add(
              root.relativize(document) + " -> " + rawTarget + " (resolved as " + resolved + ")");
        }
      }
    }

    failures.sort(Comparator.naturalOrder());
    assertTrue(
        failures.isEmpty(),
        () -> "Broken repository-local documentation targets:\n" + String.join("\n", failures));
  }

  @Test
  void skipsGeneratedAndGitDirectoriesBeforeVisitingTheirChildren(@TempDir Path root)
      throws IOException {
    Path readme = Files.writeString(root.resolve("README.md"), "# Source documentation\n");
    Path docs = Files.createDirectories(root.resolve("module/docs"));
    Path guide = Files.writeString(docs.resolve("guide.md"), "# Source guide\n");
    for (String ignored : IGNORED_DIRECTORIES) {
      Path generated =
          Files.createDirectories(root.resolve("module").resolve(ignored).resolve("nested"));
      Files.writeString(generated.resolve("generated.md"), "[Generated link](missing.md)\n");
    }
    List<Path> visitedDirectories = new ArrayList<>();
    MarkdownVisitor visitor =
        new MarkdownVisitor(root) {
          @Override
          public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
              throws IOException {
            visitedDirectories.add(directory);
            return super.preVisitDirectory(directory, attributes);
          }
        };

    Files.walkFileTree(root, visitor);

    assertEquals(List.of(readme, guide).stream().sorted().toList(), visitor.documents());
    assertEquals(visitor.documents(), markdownDocuments(root));
    assertTrue(visitedDirectories.contains(docs));
    for (String ignored : IGNORED_DIRECTORIES) {
      assertFalse(
          visitedDirectories.contains(root.resolve("module").resolve(ignored).resolve("nested")),
          "Excluded directories must be pruned before their children are visited");
    }
  }

  private static List<Path> markdownDocuments(Path root) throws IOException {
    MarkdownVisitor visitor = new MarkdownVisitor(root);
    Files.walkFileTree(root, visitor);
    return visitor.documents();
  }

  private static class MarkdownVisitor extends SimpleFileVisitor<Path> {
    private final Path root;
    private final List<Path> documents = new ArrayList<>();

    private MarkdownVisitor(Path root) {
      this.root = root;
    }

    @Override
    public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
        throws IOException {
      if (!directory.equals(root)
          && IGNORED_DIRECTORIES.contains(directory.getFileName().toString())) {
        return FileVisitResult.SKIP_SUBTREE;
      }
      return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
      if (file.getFileName().toString().endsWith(".md")
          && (attributes.isRegularFile()
              || (attributes.isSymbolicLink() && Files.isRegularFile(file)))) {
        documents.add(file);
      }
      return FileVisitResult.CONTINUE;
    }

    private List<Path> documents() {
      return documents.stream().sorted().toList();
    }
  }

  private static String normalizedLocalTarget(String rawTarget) {
    String target = rawTarget;
    if (target.startsWith("<") && target.endsWith(">")) {
      target = target.substring(1, target.length() - 1);
    }
    if (target.startsWith("http://")
        || target.startsWith("https://")
        || target.startsWith("mailto:")
        || target.startsWith("data:")
        || target.startsWith("#")) {
      return null;
    }
    int titleSeparator = target.indexOf(" \"");
    if (titleSeparator >= 0) {
      target = target.substring(0, titleSeparator);
    }
    int fragment = target.indexOf('#');
    if (fragment >= 0) {
      target = target.substring(0, fragment);
    }
    int query = target.indexOf('?');
    if (query >= 0) {
      target = target.substring(0, query);
    }
    if (target.isBlank()) {
      return null;
    }
    return URLDecoder.decode(target, StandardCharsets.UTF_8);
  }

  private static Path repositoryRoot() {
    Path current = Path.of("").toAbsolutePath().normalize();
    while (current != null) {
      if (Files.isRegularFile(current.resolve("README.md"))
          && Files.isRegularFile(current.resolve("pom.xml"))
          && Files.isDirectory(current.resolve("docs"))) {
        return current;
      }
      current = current.getParent();
    }
    throw new IllegalStateException("Could not locate repository root from test working directory");
  }
}
