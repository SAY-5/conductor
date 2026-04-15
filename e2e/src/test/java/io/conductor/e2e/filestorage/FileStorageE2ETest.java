/*
 * Copyright 2026 Conductor Authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package io.conductor.e2e.filestorage;

import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.netflix.conductor.client.http.ConductorClient;
import com.netflix.conductor.client.http.ConductorClientRequest;
import com.netflix.conductor.client.http.ConductorClientRequest.Method;

import com.fasterxml.jackson.core.type.TypeReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E2E tests for file storage REST API. Requires: Conductor server with file-storage.enabled=true +
 * storage backend.
 *
 * <p>Run via: e2e/run_tests-file-storage.sh Or: RUN_E2E=true ./gradlew :conductor-e2e:test --tests
 * "io.conductor.e2e.filestorage.*"
 */
class FileStorageE2ETest {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final String PREFIX = "conductor://file/";

    private static ConductorClient client;

    @BeforeAll
    static void setUp() {
        String serverHost =
                System.getProperty(
                        "SERVER_ROOT_URI",
                        System.getenv().getOrDefault("SERVER_ROOT_URI", "http://localhost:8000"));
        String basePath = serverHost.endsWith("/api") ? serverHost : serverHost + "/api";
        client = ConductorClient.builder().basePath(basePath).readTimeout(30_000).build();
    }

    @Test
    void testCreateFileReturnsFileHandleId() {
        Map<String, Object> response = createTestFile("test.pdf", "application/pdf", 1024);

        assertNotNull(response.get("fileHandleId"));
        assertTrue(response.get("fileHandleId").toString().startsWith(PREFIX));
        assertEquals("test.pdf", response.get("fileName"));
        assertEquals("application/pdf", response.get("contentType"));
        assertEquals("UPLOADING", response.get("uploadStatus"));
        assertNotNull(response.get("uploadUrl"));
        assertNotNull(response.get("createdAt"));
    }

    @Test
    void testGetUploadUrlReturnsFreshUrl() {
        Map<String, Object> created = createTestFile("data.bin", "application/octet-stream", 512);
        String fileId = fileIdFromResponse(created);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.GET)
                        .path("/files/" + fileId + "/upload-url")
                        .build();
        Map<String, Object> urlResponse = client.execute(request, MAP_TYPE).getData();

        assertEquals(created.get("fileHandleId"), urlResponse.get("fileHandleId"));
        assertNotNull(urlResponse.get("uploadUrl"));
    }

    @Test
    void testGetFileMetadata() {
        Map<String, Object> created = createTestFile("doc.txt", "text/plain", 256);
        String fileId = fileIdFromResponse(created);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.GET)
                        .path("/files/" + fileId)
                        .build();
        Map<String, Object> handle = client.execute(request, MAP_TYPE).getData();

        assertEquals(created.get("fileHandleId"), handle.get("fileHandleId"));
        assertEquals("doc.txt", handle.get("fileName"));
        assertEquals("text/plain", handle.get("contentType"));
        assertEquals("UPLOADING", handle.get("uploadStatus"));
    }

    @Test
    void testFileNotFoundReturns404() {
        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.GET)
                        .path("/files/nonexistent-uuid")
                        .build();
        try {
            client.execute(request, MAP_TYPE);
            fail("Expected 404");
        } catch (Exception e) {
            assertTrue(
                    e.getMessage().contains("404") || e.getMessage().contains("Not Found"),
                    "Expected 404 but got: " + e.getMessage());
        }
    }

    @Test
    void testFileTooLargeRejected() {
        Map<String, Object> body =
                Map.of(
                        "fileName", "huge.bin",
                        "contentType", "application/octet-stream",
                        "fileSize", 6L * 1024 * 1024 * 1024);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.POST)
                        .path("/files")
                        .body(body)
                        .build();
        try {
            client.execute(request, MAP_TYPE);
            fail("Expected 413");
        } catch (Exception e) {
            assertTrue(
                    e.getMessage().contains("413")
                            || e.getMessage().contains("too large")
                            || e.getMessage().contains("PAYLOAD_TOO_LARGE"),
                    "Expected 413 but got: " + e.getMessage());
        }
    }

    @Test
    void testInitiateMultipartUpload() {
        Map<String, Object> created =
                createTestFile("large.bin", "application/octet-stream", 200 * 1024 * 1024);
        String fileId = fileIdFromResponse(created);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.POST)
                        .path("/files/" + fileId + "/multipart")
                        .build();
        Map<String, Object> response = client.execute(request, MAP_TYPE).getData();

        assertEquals(created.get("fileHandleId"), response.get("fileHandleId"));
        assertNotNull(response.get("uploadId"));
    }

    @Test
    void testDownloadUrlRequiresUploadedStatus() {
        Map<String, Object> created =
                createTestFile("pending.bin", "application/octet-stream", 100);
        String fileId = fileIdFromResponse(created);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.GET)
                        .path("/files/" + fileId + "/download-url")
                        .build();
        try {
            client.execute(request, MAP_TYPE);
            fail("Expected 400 — file not yet uploaded");
        } catch (Exception e) {
            assertTrue(
                    e.getMessage().contains("400") || e.getMessage().contains("not yet uploaded"),
                    "Expected 400 but got: " + e.getMessage());
        }
    }

    @Test
    void testStorageTypeInMetadata() {
        Map<String, Object> created = createTestFile("typed.bin", "application/octet-stream", 100);
        String fileId = fileIdFromResponse(created);

        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.GET)
                        .path("/files/" + fileId)
                        .build();
        Map<String, Object> handle = client.execute(request, MAP_TYPE).getData();

        assertNotNull(handle.get("storageType"));
    }

    private static Map<String, Object> createTestFile(
            String fileName, String contentType, long fileSize) {
        Map<String, Object> body =
                Map.of("fileName", fileName, "contentType", contentType, "fileSize", fileSize);
        ConductorClientRequest request =
                ConductorClientRequest.builder()
                        .method(Method.POST)
                        .path("/files")
                        .body(body)
                        .build();
        return client.execute(request, MAP_TYPE).getData();
    }

    private static String fileIdFromResponse(Map<String, Object> response) {
        String fileHandleId = response.get("fileHandleId").toString();
        return fileHandleId.startsWith(PREFIX)
                ? fileHandleId.substring(PREFIX.length())
                : fileHandleId;
    }
}
