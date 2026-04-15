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

import org.conductoross.conductor.core.exception.FileStorageException
import org.conductoross.conductor.core.storage.FileStorageService
import org.conductoross.conductor.model.file.FileIdToFileHandleIdConverter
import org.conductoross.conductor.model.file.FileUploadRequest
import org.conductoross.conductor.model.file.FileUploadStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.spock.Testcontainers
import org.testcontainers.utility.DockerImageName

import com.netflix.conductor.ConductorTestApp
import com.netflix.conductor.core.exception.NotFoundException
import com.netflix.conductor.test.base.AbstractSpecification
import com.netflix.conductor.test.config.FakeGcsFileStorageConfiguration

import com.google.cloud.NoCredentials
import com.google.cloud.storage.BlobId
import com.google.cloud.storage.BlobInfo
import com.google.cloud.storage.Storage
import com.google.cloud.storage.StorageOptions
import spock.lang.Shared
import spock.lang.Tag

@Tag("file-storage-integration")
@Testcontainers
@SpringBootTest(classes = ConductorTestApp.class)
@TestPropertySource(properties = [
        "conductor.file-storage.enabled=true",
        "conductor.file-storage.type=gcs",
        "conductor.file-storage.gcs.bucket-name=conductor-file-storage-test",
        "conductor.file-storage.gcs.project-id=fake"
])
@Import(FakeGcsFileStorageConfiguration)
class GcsFileStorageSpec extends AbstractSpecification {

    static final int FAKE_GCS_PORT = 4443

    @Shared
    static GenericContainer fakeGcs = new GenericContainer(
            DockerImageName.parse("fsouza/fake-gcs-server:latest"))
            .withExposedPorts(FAKE_GCS_PORT)
            .withCommand('-scheme', 'http', '-public-host', "localhost:${FAKE_GCS_PORT}")
            .waitingFor(Wait.forLogMessage('.*server started at.*', 1))

    @Autowired
    FileStorageService fileStorageService

    @Shared
    static Storage testStorage

    @Shared
    static String BUCKET = 'conductor-file-storage-test'

    def setupSpec() {
        fakeGcs.start()
        def endpoint = "http://${fakeGcs.host}:${fakeGcs.getMappedPort(FAKE_GCS_PORT)}"
        FakeGcsFileStorageConfiguration.setEndpoint(endpoint)
        testStorage = StorageOptions.newBuilder()
                .setProjectId('fake')
                .setHost(endpoint)
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService()
    }

    def "create file returns UPLOADING handle"() {
        when:
        def response = fileStorageService.createFile(newRequest('report.pdf', 'application/pdf', 1024L))

        then:
        response.fileHandleId != null
        response.uploadStatus == FileUploadStatus.UPLOADING
        response.uploadUrl != null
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
        fileStorageService.getDownloadUrl(fileId)

        then:
        thrown(IllegalArgumentException)
    }

    def "full lifecycle: create → upload → confirm → download URL"() {
        given:
        byte[] payload = 'hello GCS'.bytes
        def created = fileStorageService.createFile(newRequest('test.txt', 'text/plain', payload.length as long))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)
        def storagePath = "files/${fileId}/test.txt"
        // fake-gcs-server does not handle signed URLs on XML-API paths (signed PUT/GET at
        // /<bucket>/<object> returns 404), so we write the blob via the JSON API directly.
        // The assertion below still verifies that confirmUpload → getStorageFileInfo correctly
        // finds the object in the bucket.
        testStorage.create(BlobInfo.newBuilder(BlobId.of(BUCKET, storagePath)).build(), payload)

        when:
        def confirmed = fileStorageService.confirmUpload(fileId)
        def download = fileStorageService.getDownloadUrl(fileId)

        then:
        confirmed.uploadStatus == FileUploadStatus.UPLOADED
        download.downloadUrl != null
        download.downloadUrl.contains('X-Goog-Signature')
    }

    private static FileUploadRequest newRequest(String name, String type, long size) {
        def req = new FileUploadRequest()
        req.setFileName(name)
        req.setContentType(type)
        req.setFileSize(size)
        return req
    }
}
