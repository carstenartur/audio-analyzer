package org.hammer.audio.experimental.acoustic.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.hammer.audio.geometry.Vector2;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AcousticMeasurementTest {
  @TempDir Path dir;

  @Test
  void compactArrayExposesEveryExactAliasAndExportsAllCandidatePairs() throws Exception {
    var design = DelayMeasurementDesign.analyze(DelayExperiment.simulation());
    var train = design.training();
    assertEquals(64L, design.pairPlansChecked());
    assertEquals(74, train.distinctSignatures());
    assertEquals(17, train.aliasedPairs());
    assertFalse(train.robust());
    var out = new StringWriter();
    DelayMeasurementDesign.exportTable(design, out);
    var lines = out.toString().lines().toList();
    assertEquals(82, lines.size());
    assertEquals("id\tclass\tbaseline\tm0-m1\tm0-m2\tm0-m3\tm1-m2\tm1-m3\tm2-m3", lines.getFirst());
    assertTrue(lines.get(1).startsWith("p0\tp0\t\t"));
    var headers = Arrays.asList(lines.getFirst().split("\t"));
    for (var alias : train.aliases()) {
      for (int index : alias.pointIndices()) {
        var row = lines.get(index + 1).split("\t");
        assertEquals(
            alias.samples(),
            design.pairs().stream()
                .map(name -> Integer.parseInt(row[headers.indexOf(name)]))
                .toList());
      }
    }
  }

  @Test
  void allFourOfEightLayoutsAreSearchedAndHeldOutPlanStaysFixed() {
    var design = DelayMeasurementDesign.analyze(DelayExperiment.perimeter());
    assertEquals(70, design.layoutsChecked());
    assertEquals(70 * (1 + 6 + 15), design.pairPlansChecked());
    assertEquals(9, design.training().gapSamples());
    assertEquals(List.of(0, 1, 4, 6), design.microphones());
    assertEquals(List.of("m0-m1", "m4-m6"), design.pairs());
    assertEquals(64, design.heldOut().points());
    assertEquals(10, design.heldOut().gapSamples());
    assertTrue(design.heldOut().robust());
  }

  @Test
  void adversarialNoiseIntervalsTouchAtEqualityAndEmptyPlanCollides() {
    var mics = List.of(new Vector2(0, 0), new Vector2(2, 0));
    var nearA = new Vector2(0.5, 0);
    var nearB = new Vector2(1.5, 0);
    var input = new DelayExperiment(mics, 2, List.of(nearA, nearB), List.of(), 1, 8, 2, 4);
    var train = DelayMeasurementDesign.analyze(input).training();
    assertEquals(8, train.gapSamples());
    assertFalse(train.robust());
    var empty = new DelayExperiment(mics, 2, List.of(nearA, nearB), List.of(), 0, 8, 2, 0);
    var design = DelayMeasurementDesign.analyze(empty);
    assertEquals(List.of(), design.pairs());
    assertEquals(1, design.training().aliasedPairs());
    assertEquals(List.of(0, 1), design.training().aliases().getFirst().pointIndices());
    assertThrows(
        IllegalArgumentException.class, () -> new DelayExperiment(mics, 2, mics, mics, 1, 8, 2, 0));
  }

  @Test
  void headlessCommandsRoundTripCustomGeometryAndMachineReadableReport() throws Exception {
    var out = new ByteArrayOutputStream();
    var config = dir.resolve("config.json");
    var table = dir.resolve("delays.tsv");
    try (var print = new PrintStream(out, true, StandardCharsets.UTF_8)) {
      AcousticMeasurementCli.run(new String[] {"tdoa-example", "perimeter"}, print);
      Files.write(config, out.toByteArray());
      out.reset();
      AcousticMeasurementCli.run(new String[] {"tdoa", config.toString(), table.toString()}, print);
      var tree = new JsonMapper().readTree(out.toByteArray());
      assertEquals(9, tree.path("training").path("gapSamples").intValue());
      assertEquals(82, Files.readAllLines(table).size());
      assertThrows(
          IllegalArgumentException.class,
          () ->
              AcousticMeasurementCli.run(
                  new String[] {"tdoa", config.toString(), config.toString()}, print));
      assertThrows(
          IllegalArgumentException.class,
          () -> AcousticMeasurementCli.run(new String[] {"bad"}, print));
    }
  }

  @Test
  void detectorRejectsOutOfBandSoundWithoutGuessingABit() throws Exception {
    byte[] pcm = new byte[3200];
    for (int i = 0; i < pcm.length / 2; i++) {
      int sample = (int) Math.round(8000 * Math.sin(2 * Math.PI * 3000 * i / 16000));
      pcm[2 * i] = (byte) sample;
      pcm[2 * i + 1] = (byte) (sample >> 8);
    }
    var wave = dir.resolve("out-of-band.wav");
    try (var frames =
        new AudioInputStream(
            new ByteArrayInputStream(pcm),
            new AudioFormat(16000, 16, 1, true, false),
            pcm.length / 2)) {
      AudioSystem.write(frames, AudioFileFormat.Type.WAVE, wave.toFile());
    }
    assertTrue(AcousticMarker.read(wave).isEmpty());
  }

  @Test
  void waveformObservationsPreserveZeroAndDropWholeErasedSlots() throws Exception {
    Path source = dir.resolve("event.wav");
    var out = new ByteArrayOutputStream();
    try (var print = new PrintStream(out, true, StandardCharsets.UTF_8)) {
      AcousticMeasurementCli.run(new String[] {"tone-write", "010_1", source.toString()}, print);
      AcousticMeasurementCli.run(new String[] {"tone-read", source.toString()}, print);
    }
    assertEquals("0101", out.toString(StandardCharsets.UTF_8).strip());
    AcousticMarker.write("__", source);
    assertTrue(AcousticMarker.read(source).isEmpty());
    AcousticMarker.write("11100", source);
    assertEquals("11100", AcousticMarker.read(source));
    byte[] bytes = Files.readAllBytes(source);
    Files.write(source, Arrays.copyOf(bytes, bytes.length - 566));
    assertThrows(java.io.IOException.class, () -> AcousticMarker.read(source));
    assertThrows(IllegalArgumentException.class, () -> AcousticMarker.write("23", source));
  }
}
