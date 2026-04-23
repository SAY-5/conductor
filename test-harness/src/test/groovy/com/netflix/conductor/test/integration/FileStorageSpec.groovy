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
package com.netflix.conductor.test.integration

import java.nio.file.Files
import java.nio.file.Path

import org.conductoross.conductor.core.exception.FileStorageException
import org.conductoross.conductor.core.storage.FileStorageService
import org.conductoross.conductor.model.file.FileIdToFileHandleIdConverter
import org.conductoross.conductor.model.file.FileUploadRequest
import org.conductoross.conductor.model.file.FileUploadStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.TestPropertySource

import com.netflix.conductor.core.exception.NotFoundException
import com.netflix.conductor.test.base.AbstractSpecification

/**
 * Integration tests for the file-storage feature backed by the local FS adapter.
 * Beans are injected the same way every other spec in this package does it:
 * inherit {@link AbstractSpecification} (which provides {@code @SpringBootTest}
 * + the Redis testcontainer) and override only the feature-specific properties
 * via {@code @TestPropertySource}.
 */
@TestPropertySource(properties = [
        "conductor.file-storage.enabled=true",
        "conductor.file-storage.type=local",
        "conductor.file-storage.local.directory=build/tmp/file-storage-spec",
        "conductor.file-storage.default-workflow-id=wf-test"
])
class FileStorageSpec extends AbstractSpecification {

    static final Path STORAGE_DIR = Path.of("build/tmp/file-storage-spec")

    @Autowired
    FileStorageService fileStorageService

    def "create file returns a pending upload response with handle id"() {
        when:
        def response = fileStorageService.createFile(newRequest('report.pdf', 'application/pdf', 1024L))

        then:
        response.fileHandleId != null
        response.fileName == 'report.pdf'
        response.uploadStatus == FileUploadStatus.UPLOADING
        response.uploadUrl != null
    }

    def "get file metadata returns correct fields"() {
        given:
        def created = fileStorageService.createFile(newRequest('doc.pdf', 'application/pdf', 2048L))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)

        when:
        def handle = fileStorageService.getFileMetadata(fileId)

        then:
        handle.fileHandleId == created.fileHandleId
        handle.fileName == 'doc.pdf'
        handle.contentType == 'application/pdf'
    }

    def "get metadata for unknown file throws NotFoundException"() {
        when:
        fileStorageService.getFileMetadata('nonexistent')

        then:
        thrown(NotFoundException)
    }

    def "file larger than maxFileSize throws FileStorageException"() {
        when:
        fileStorageService.createFile(newRequest('huge.bin', 'application/octet-stream', 6L * 1024 * 1024 * 1024))

        then:
        thrown(FileStorageException)
    }

    def "download URL requires UPLOADED status"() {
        given:
        def created = fileStorageService.createFile(newRequest('pending.bin', 'application/octet-stream', 100L))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)

        when:
        fileStorageService.getDownloadUrl(fileId, 'wf-test')

        then:
        thrown(IllegalArgumentException)
    }

    def "full lifecycle: create → confirm → download URL"() {
        given:
        def created = fileStorageService.createFile(newRequest('test.txt', 'text/plain', 5L))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)
        // Simulate real upload by dropping a file at the path the service expects
        def storagePath = STORAGE_DIR.resolve("files/${fileId}/test.txt")
        Files.createDirectories(storagePath.parent)
        Files.writeString(storagePath, 'hello')

        when:
        def confirmed = fileStorageService.confirmUpload(fileId)
        def download = fileStorageService.getDownloadUrl(fileId, 'wf-test')

        then:
        confirmed.uploadStatus == FileUploadStatus.UPLOADED
        download.downloadUrl != null
    }

    def "multipart lifecycle: initiate → part URL"() {
        given:
        def created = fileStorageService.createFile(
                newRequest('large.bin', 'application/octet-stream', 200L * 1024 * 1024))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)

        when:
        def init = fileStorageService.initiateMultipartUpload(fileId)
        def partUrl = fileStorageService.getPartUploadUrl(fileId, init.uploadId, 1)

        then:
        init.uploadId != null
        init.partSize > 0
        partUrl.uploadUrl != null
    }

    private static FileUploadRequest newRequest(String name, String type, long size) {
        def req = new FileUploadRequest()
        req.setFileName(name)
        req.setContentType(type)
        req.setFileSize(size)
        req.setWorkflowId('wf-test')
        return req
    }
}
