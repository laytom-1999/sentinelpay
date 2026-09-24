package io.sentinelpay.agent.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Loads every JSON case file from {@code evals/cases}; cases stay public in the repository. */
final class EvalCaseLoader {
  private static final List<Path> CANDIDATES =
      List.of(Path.of("evals", "cases"), Path.of("..", "..", "evals", "cases"));

  private final ObjectMapper objectMapper = new ObjectMapper();

  List<EvalCase> loadAll() {
    Path casesDir =
        CANDIDATES.stream()
            .filter(Files::isDirectory)
            .findFirst()
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "evals/cases not found from working directory " + Path.of("").toAbsolutePath()));
    try (Stream<Path> files = Files.list(casesDir)) {
      List<Path> jsonFiles =
          files.filter(file -> file.getFileName().toString().endsWith(".json")).sorted(Comparator.naturalOrder()).toList();
      if (jsonFiles.isEmpty()) {
        throw new IllegalStateException("No evaluation case files found in " + casesDir);
      }
      List<EvalCase> cases = new ArrayList<>();
      for (Path file : jsonFiles) {
        cases.addAll(List.of(objectMapper.readValue(file.toFile(), EvalCase[].class)));
      }
      return List.copyOf(cases);
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to read evaluation cases from " + casesDir, exception);
    }
  }
}
