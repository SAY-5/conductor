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
import org.testcontainers.spock.Testcontainers
import org.testcontainers.utility.DockerImageName

import com.netflix.conductor.ConductorTestApp
import com.netflix.conductor.core.exception.NotFoundException
import com.netflix.conductor.test.base.AbstractSpecification
import com.netflix.conductor.test.config.AzuriteFileStorageConfiguration

import spock.lang.Shared
import spock.lang.Tag

@Tag("file-storage-integration")
@Testcontainers
@SpringBootTest(classes = ConductorTestApp.class)
@TestPropertySource(properties = [
        "conductor.file-storage.enabled=true",
        "conductor.file-storage.type=azure-blob",
        "conductor.file-storage.azure-blob.container-name=conductor-file-storage-test"
])
@Import(AzuriteFileStorageConfiguration)
class AzureBlobFileStorageSpec extends AbstractSpecification {

    // Well-known Azurite credentials.
    static final String AZURITE_ACCOUNT_NAME = 'devstoreaccount1'
    static final String AZURITE_ACCOUNT_KEY =
            'Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw=='

    @Shared
    static GenericContainer azurite = new GenericContainer(
            DockerImageName.parse("mcr.microsoft.com/azure-storage/azurite:latest"))
            .withCommand('azurite-blob --blobHost 0.0.0.0 --skipApiVersionCheck')
            .withExposedPorts(10000)

    @Autowired
    FileStorageService fileStorageService

    def setupSpec() {
        azurite.start()
        def blobEndpoint =
                "http://${azurite.host}:${azurite.getMappedPort(10000)}/${AZURITE_ACCOUNT_NAME}"
        def cs = "DefaultEndpointsProtocol=http;" +
                "AccountName=${AZURITE_ACCOUNT_NAME};" +
                "AccountKey=${AZURITE_ACCOUNT_KEY};" +
                "BlobEndpoint=${blobEndpoint};"
        AzuriteFileStorageConfiguration.setConnectionString(cs)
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

    def "full lifecycle: create → PUT to SAS URL → confirm → GET"() {
        given:
        byte[] payload = 'hello Azure'.bytes
        def created = fileStorageService.createFile(newRequest('test.txt', 'text/plain', payload.length as long))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)

        when: "upload via the SAS URL produced by the service"
        putToSasUrl(created.uploadUrl, payload)

        and:
        def confirmed = fileStorageService.confirmUpload(fileId)
        def download = fileStorageService.getDownloadUrl(fileId)
        byte[] fetched = getFromSasUrl(download.downloadUrl)

        then:
        confirmed.uploadStatus == FileUploadStatus.UPLOADED
        fetched == payload
    }

    private static void putToSasUrl(String url, byte[] body) {
        def conn = URI.create(url).toURL().openConnection() as HttpURLConnection
        conn.requestMethod = 'PUT'
        conn.doOutput = true
        // Azure block-blob PUT requires this header.
        conn.setRequestProperty('x-ms-blob-type', 'BlockBlob')
        conn.outputStream.withStream { it.write(body) }
        assert conn.responseCode in (200..299)
        conn.disconnect()
    }

    private static byte[] getFromSasUrl(String url) {
        def conn = URI.create(url).toURL().openConnection() as HttpURLConnection
        conn.requestMethod = 'GET'
        try {
            assert conn.responseCode in (200..299)
            return conn.inputStream.bytes
        } finally {
            conn.disconnect()
        }
    }

    private static FileUploadRequest newRequest(String name, String type, long size) {
        def req = new FileUploadRequest()
        req.setFileName(name)
        req.setContentType(type)
        req.setFileSize(size)
        return req
    }
}
