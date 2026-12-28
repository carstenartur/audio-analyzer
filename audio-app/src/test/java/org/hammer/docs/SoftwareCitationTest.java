package org.hammer.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

/** Checks both packaged SDK dependencies against the reviewed release citation, offline. */
class SoftwareCitationTest {
  private static final String PROJECT = "10.5281/zenodo.20880130";
  private static final String RELEASE = "10.5281/zenodo.25135591";
  private static final String SDK = "0.5.5";
  private static final String SDK_DOI = "10.5281/zenodo.25141550";
  private static final Path ROOT =
      Files.isRegularFile(Path.of("CITATION.cff")) ? Path.of(".") : Path.of("..");

  private static JsonNode read(String file, ObjectMapper mapper) throws IOException {
    return mapper
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .readTree(ROOT.resolve(file).toFile());
  }

  @Test
  void archiveIdentityMatchesProject() throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    var pom =
        factory.newDocumentBuilder().parse(ROOT.resolve("pom.xml").toFile()).getDocumentElement();
    String version = pom.getElementsByTagName("version").item(0).getTextContent();
    assertEquals(SDK, pom.getElementsByTagName("regelsuche.sdk.version").item(0).getTextContent());
    assertEquals(0, pom.getElementsByTagName("regelsuche.sdk.repository").getLength());
    var cff = read("CITATION.cff", new ObjectMapper(new YAMLFactory()));
    var zenodo = read(".zenodo.json", new ObjectMapper());
    assertEquals(version, read("codemeta.json", new ObjectMapper()).path("version").asText());
    for (var metadata : List.of(cff, zenodo)) {
      assertEquals("Audio Analyzer", metadata.path("title").asText());
      assertEquals(version, metadata.path("version").asText());
      assertFalse(
          metadata.has("doi"), "A historical release DOI cannot identify the current source");
    }
    assertEquals("doi", cff.at("/identifiers/0/type").asText());
    assertEquals(PROJECT, cff.at("/identifiers/0/value").asText());
    assertEquals(
        "https://orcid.org/" + zenodo.at("/creators/0/orcid").asText(),
        cff.at("/authors/0/orcid").asText());
    assertEquals(cff.get("license"), zenodo.get("license"));
    verifyReference(cff, zenodo);
  }

  private static void verifyReference(JsonNode cff, JsonNode zenodo) {
    var sdk = cff.at("/references/0");
    assertEquals("software", sdk.path("type").asText());
    assertEquals("Regelsuche", sdk.path("title").asText());
    assertEquals(SDK, sdk.path("version").asText());
    assertEquals(SDK_DOI, sdk.path("doi").asText());
    List<String> dois = new ArrayList<>();
    for (var link : zenodo.path("related_identifiers")) {
      if ("doi".equals(link.path("scheme").asText())) {
        assertEquals("references", link.path("relation").asText());
        assertEquals("software", link.path("resource_type").asText());
        dois.add(link.path("identifier").asText());
      }
    }
    assertEquals(List.of(SDK_DOI), dois);
  }

  @Test
  void rejectsProjectDoiInPlaceOfSdkReleaseAndObsoletePreview() throws IOException {
    var cff = read("CITATION.cff", new ObjectMapper(new YAMLFactory()));
    var zenodo = read(".zenodo.json", new ObjectMapper());
    verifyReference(cff, zenodo);
    var sdk = (ObjectNode) cff.at("/references/0");
    sdk.put("doi", "10.5281/zenodo.20951899");
    assertThrows(AssertionError.class, () -> verifyReference(cff, zenodo));
    sdk.put("doi", SDK_DOI);
    sdk.put("version", "0.5.5-preview.3");
    assertThrows(AssertionError.class, () -> verifyReference(cff, zenodo));
  }

  @Test
  void resolvedSdkJarsMatchTheCitedVersion() throws IOException {
    for (String artifact : List.of("regelsuche-discovery-sdk", "regelsuche-optimization-sdk")) {
      String path = "META-INF/maven/io.github.carstenartur/" + artifact + "/pom.properties";
      var resources = Collections.list(getClass().getClassLoader().getResources(path));
      assertEquals(1, resources.size(), artifact + " missing or duplicated");
      var properties = new Properties();
      try (var stream = resources.getFirst().openStream()) {
        properties.load(stream);
      }
      assertEquals(artifact, properties.getProperty("artifactId"));
      assertEquals(SDK, properties.getProperty("version"), artifact);
    }
  }

  @Test
  void documentationSeparatesHistoricalPreviewFromStableSdk() throws IOException {
    String readme = Files.readString(ROOT.resolve("README.md"));
    assertTrue(readme.contains("## AI-use disclosure"));
    assertTrue(readme.contains("AI-assisted contributions from GitHub Copilot"));
    assertTrue(readme.contains("https://github.com/carstenartur/audio-analyzer/pull/250"));
    assertTrue(
        readme.contains(
            "https://github.com/carstenartur/audio-analyzer/commit/200973fa074ea22d3745a42085acfa3a9078f311"));
    assertTrue(readme.contains("verification is not independent human review."));
    assertTrue(
        readme.contains(
            "https://zenodo.org/badge/DOI/" + PROJECT + ".svg)](https://doi.org/" + PROJECT + ")"));
    for (String file : List.of("README.md", "CITATION.md", "docs/features/signal-model.md")) {
      String text = Files.readString(ROOT.resolve(file));
      assertTrue(text.contains("[Audio Analyzer 0.1.0](https://doi.org/" + RELEASE + ")"), file);
      assertTrue(text.contains("[Regelsuche " + SDK + "](https://doi.org/" + SDK_DOI + ")"), file);
      assertTrue(text.contains("0.5.5-preview.3"), file);
      assertTrue(text.contains("9138b62f93bc3d7d07f7c9f567021cccb3f15186"), file);
    }
  }
}
