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
package org.conductoross.conductor.core.storage;

import java.util.List;

import org.conductoross.conductor.core.exception.FileStorageException;
import org.conductoross.conductor.model.file.*;
import org.junit.Before;
import org.junit.Test;

import com.netflix.conductor.core.exception.ConflictException;
import com.netflix.conductor.core.exception.NonTransientException;
import com.netflix.conductor.core.exception.NotFoundException;

import static org.junit.Assert.*;

public class FileStorageServiceImplTest {

    private StubFileStorage fileStorage;
    private StubFileMetadataDAO fileMetadataDAO;
    private FileStorageProperties properties;
    private FileStorageServiceImpl service;

    @Before
    public void setUp() {
        fileStorage = new StubFileStorage();
        fileMetadataDAO = new StubFileMetadataDAO();
        properties = new FileStorageProperties();
        service = new FileStorageServiceImpl(fileStorage, fileMetadataDAO, properties);
    }

    @Test
    public void testCreateFile() {
        FileUploadRequest request = newRequest("report.pdf", "application/pdf", 1024);

        FileUploadResponse response = service.createFile(request);

        assertNotNull(response.getFileHandleId());
        assertTrue(response.getFileHandleId().startsWith(FileIdToFileHandleIdConverter.PREFIX));
        assertEquals("report.pdf", response.getFileName());
        assertEquals("application/pdf", response.getContentType());
        assertEquals(1024, response.getFileSize());
        assertEquals(StorageType.LOCAL, response.getStorageType());
        assertEquals(FileUploadStatus.UPLOADING, response.getUploadStatus());
        assertNotNull(response.getUploadUrl());
        assertTrue(response.getUploadUrlExpiresAt() > 0);
        assertTrue(response.getCreatedAt() > 0);
    }

    @Test(expected = FileStorageException.class)
    public void testCreateFileExceedsMaxSize() {
        FileUploadRequest request =
                newRequest("huge.bin", "application/octet-stream", 6L * 1024 * 1024 * 1024);
        service.createFile(request);
    }

    @Test
    public void testGetUploadUrl() {
        String fileId = createTestFileId();
        FileUploadUrlResponse response = service.getUploadUrl(fileId);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertNotNull(response.getUploadUrl());
        assertTrue(response.getExpiresAt() > 0);
    }

    @Test(expected = NotFoundException.class)
    public void testGetUploadUrlNotFound() {
        service.getUploadUrl("nonexistent");
    }

    @Test
    public void testConfirmUpload() {
        String fileId = createTestFileId();
        simulateFileOnStorage(fileId);

        FileUploadCompleteResponse response = service.confirmUpload(fileId);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertEquals(FileUploadStatus.UPLOADED, response.getUploadStatus());
    }

    @Test(expected = ConflictException.class)
    public void testConfirmUploadAlreadyUploaded() {
        String fileId = createTestFileId();
        simulateFileOnStorage(fileId);

        service.confirmUpload(fileId);
        service.confirmUpload(fileId);
    }

    @Test(expected = NonTransientException.class)
    public void testConfirmUploadFileNotOnStorage() {
        String fileId = createTestFileId();
        service.confirmUpload(fileId);
    }

    @Test
    public void testGetDownloadUrl() {
        String fileId = createTestFileId();
        simulateFileOnStorage(fileId);
        service.confirmUpload(fileId);

        FileDownloadUrlResponse response = service.getDownloadUrl(fileId);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertNotNull(response.getDownloadUrl());
        assertTrue(response.getExpiresAt() > 0);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testGetDownloadUrlNotUploaded() {
        String fileId = createTestFileId();
        service.getDownloadUrl(fileId);
    }

    @Test
    public void testGetFileMetadata() {
        String fileId = createTestFileId();

        FileHandle handle = service.getFileMetadata(fileId);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), handle.getFileHandleId());
        assertEquals("report.pdf", handle.getFileName());
        assertEquals(StorageType.LOCAL, handle.getStorageType());
    }

    @Test(expected = NotFoundException.class)
    public void testGetFileMetadataNotFound() {
        service.getFileMetadata("nonexistent");
    }

    @Test
    public void testInitiateMultipartUpload() {
        String fileId = createTestFileId();
        MultipartInitResponse response = service.initiateMultipartUpload(fileId);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertNotNull(response.getUploadId());
        assertTrue(response.getPartSize() > 0);
    }

    @Test
    public void testGetPartUploadUrl() {
        String fileId = createTestFileId();
        FileUploadUrlResponse response = service.getPartUploadUrl(fileId, "upload-123", 1);

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertNotNull(response.getUploadUrl());
        assertTrue(response.getExpiresAt() > 0);
    }

    @Test
    public void testCompleteMultipartUpload() {
        String fileId = createTestFileId();
        FileUploadCompleteResponse response =
                service.completeMultipartUpload(fileId, "upload-123", List.of("etag1", "etag2"));

        assertEquals(
                FileIdToFileHandleIdConverter.toFileHandleId(fileId), response.getFileHandleId());
        assertEquals(FileUploadStatus.UPLOADED, response.getUploadStatus());
    }

    private String createTestFileId() {
        FileUploadResponse created =
                service.createFile(newRequest("report.pdf", "application/pdf", 1024));
        return FileIdToFileHandleIdConverter.toFileId(created.getFileHandleId());
    }

    private FileUploadRequest newRequest(String name, String contentType, long size) {
        FileUploadRequest request = new FileUploadRequest();
        request.setFileName(name);
        request.setContentType(contentType);
        request.setFileSize(size);
        return request;
    }

    private void simulateFileOnStorage(String fileId) {
        String storagePath = fileMetadataDAO.getFileMetadata(fileId).getStoragePath();
        fileStorage.putFile(storagePath, new byte[] {1, 2, 3});
    }
}
