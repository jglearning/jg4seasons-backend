package com.jglearning.gradingeval;

import com.jglearning.gradingeval.compare.RunCells;
import com.jglearning.gradingeval.metrics.CellOutcome;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실행 폴더 {@code <시각>-<평가셋>-v<n>-<모델>/}: {@code run.json}(실행 기록·지표·반복 비교), {@code cells.jsonl}(칸 결과 한 줄씩),
 * {@code report.md}. 다음 실행의 {@code --compare}가 이 폴더를 다시 읽음.
 */
public final class RunStore {

    static final String RUN_JSON = "run.json";
    static final String CELLS = "cells.jsonl";
    static final String REPORT = "report.md";

    private static final DateTimeFormatter DIR_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private RunStore() {}

    /** 결과 폴더 위치를 모델 호출 전에 만들어 보고 쓸 수 있는지 확인 */
    public static void prepareRoot(Path outRoot) {
        try {
            Files.createDirectories(outRoot);
        } catch (IOException e) {
            throw new UncheckedIOException("결과 폴더를 만들지 못함: " + outRoot, e);
        }
        if (!Files.isWritable(outRoot)) {
            throw new UncheckedIOException(new IOException("결과 폴더에 쓸 수 없음: " + outRoot));
        }
    }

    /** 실행 폴더를 만들고 결과 표까지 씀 */
    public static Path write(Path outRoot, RunResult result, String reportMarkdown) {
        Path dir = writeRun(outRoot, result);
        writeReport(dir, reportMarkdown);
        return dir;
    }

    /**
     * 실행 폴더를 새로 만들어 run.json·cells.jsonl을 쓰고 경로를 돌려줌. 결과 표(비교 포함)보다 먼저 써서 비교가 실패해도 칸 결과가 남게 함. 같은 이름 폴더가
     * 있으면 {@code -2}, {@code -3}…을 붙임(덮어쓰지 않음)
     */
    public static Path writeRun(Path outRoot, RunResult result) {
        RunRecord r = result.record();
        String name = DIR_TIME.format(Instant.parse(r.startedAt())) + "-" + safe(r.setName()) + "-v" + r.setVersion()
                + "-" + safe(r.requestedModel());
        Path dir = null;
        try {
            Files.createDirectories(outRoot);
            dir = createFresh(outRoot, name);
            Map<String, Object> run = new LinkedHashMap<>();
            run.put("record", r);
            run.put("report", result.report());
            run.put("repeat", result.repeat());
            run.put("photos", result.photos());
            Files.writeString(
                    dir.resolve(RUN_JSON),
                    JSON.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(run),
                    StandardCharsets.UTF_8);
            StringBuilder lines = new StringBuilder();
            for (CellOutcome cell : result.cells()) {
                lines.append(JSON.writeValueAsString(cell)).append('\n');
            }
            Files.writeString(dir.resolve(CELLS), lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("실행 결과를 쓰지 못함: " + (dir == null ? outRoot : dir), e);
        }
        return dir;
    }

    public static void writeReport(Path runDir, String reportMarkdown) {
        try {
            Files.writeString(runDir.resolve(REPORT), reportMarkdown, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("결과 표를 쓰지 못함: " + runDir, e);
        }
    }

    private static Path createFresh(Path outRoot, String name) throws IOException {
        for (int n = 1; ; n++) {
            Path dir = outRoot.resolve(n == 1 ? name : name + "-" + n);
            try {
                return Files.createDirectory(dir);
            } catch (FileAlreadyExistsException e) {
                // 같은 초에 시작한 실행이 이미 있음 → 다음 번호
            }
        }
    }

    /** 저장한 실행을 같은 칸 비교용으로 읽음 */
    public static RunCells loadCells(Path runDir) {
        try {
            JsonNode run = JSON.readTree(Files.readString(runDir.resolve(RUN_JSON), StandardCharsets.UTF_8));
            RunRecord record = JSON.treeToValue(run.get("record"), RunRecord.class);
            List<CellOutcome> cells = new ArrayList<>();
            for (String line : Files.readAllLines(runDir.resolve(CELLS), StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    cells.add(JSON.readValue(line, CellOutcome.class));
                }
            }
            return new RunCells(
                    record.setName(),
                    record.setVersion(),
                    record.modelLabel(),
                    record.promptVersion(),
                    cells,
                    record.failedPhotos().keySet());
        } catch (IOException e) {
            throw new UncheckedIOException("이전 실행을 읽지 못함: " + runDir, e);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("이전 실행 형식 오류: " + runDir + " " + e.getOriginalMessage(), e);
        }
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
