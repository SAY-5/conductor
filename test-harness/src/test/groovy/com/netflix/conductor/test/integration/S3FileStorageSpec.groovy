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

import java.net.URI

import org.conductoross.conductor.core.exception.FileStorageException
import org.conductoross.conductor.core.storage.FileStorageService
import org.conductoross.conductor.model.file.FileIdToFileHandleIdConverter
import org.conductoross.conductor.model.file.FileUploadRequest
import org.conductoross.conductor.model.file.FileUploadStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.spock.Testcontainers
import org.testcontainers.utility.DockerImageName

import com.netflix.conductor.ConductorTestApp
import com.netflix.conductor.core.exception.NotFoundException
import com.netflix.conductor.test.base.AbstractSpecification
import com.netflix.conductor.test.config.LocalStackS3FileStorageConfiguration

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import spock.lang.Shared
import spock.lang.Tag

@Tag("file-storage-integration")
@Testcontainers
@SpringBootTest(classes = ConductorTestApp.class)
@TestPropertySource(properties = [
        "conductor.file-storage.enabled=true",
        "conductor.file-storage.type=s3",
        "conductor.file-storage.s3.bucket-name=conductor-file-storage-test",
        "conductor.file-storage.s3.region=us-east-1"
])
@Import(LocalStackS3FileStorageConfiguration)
class S3FileStorageSpec extends AbstractSpecification {

    static final String BUCKET = 'conductor-file-storage-test'

    @Shared
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.0"))
            .withServices(LocalStackContainer.Service.S3)

    @Shared
    static S3Client testS3Client

    @Autowired
    FileStorageService fileStorageService

    def setupSpec() {
        localstack.start()
        def endpoint = localstack.getEndpointOverride(LocalStackContainer.Service.S3).toString()
        LocalStackS3FileStorageConfiguration.setLocalStackEndpoint(endpoint)

        testS3Client = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(localstack.accessKey, localstack.secretKey)))
                .forcePathStyle(true)
                .build()

        testS3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build())
    }

    def cleanupSpec() {
        testS3Client?.close()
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

    def "full lifecycle: create → PUT to signed URL → confirm → GET"() {
        given:
        byte[] payload = 'hello S3'.bytes
        def created = fileStorageService.createFile(newRequest('test.txt', 'text/plain', payload.length as long))
        def fileId = FileIdToFileHandleIdConverter.toFileId(created.fileHandleId)

        when: "upload via the pre-signed URL produced by the service"
        putToPresignedUrl(created.uploadUrl, payload)

        and:
        def confirmed = fileStorageService.confirmUpload(fileId)
        def download = fileStorageService.getDownloadUrl(fileId)
        byte[] fetched = getFromPresignedUrl(download.downloadUrl)

        then:
        confirmed.uploadStatus == FileUploadStatus.UPLOADED
        fetched == payload
    }

    private static void putToPresignedUrl(String url, byte[] body) {
        def conn = URI.create(url).toURL().openConnection() as HttpURLConnection
        conn.requestMethod = 'PUT'
        conn.doOutput = true
        conn.outputStream.withStream { it.write(body) }
        assert conn.responseCode in (200..299)
        conn.disconnect()
    }

    private static byte[] getFromPresignedUrl(String url) {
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
