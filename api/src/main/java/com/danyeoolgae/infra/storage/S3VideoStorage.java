package com.danyeoolgae.infra.storage;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListPartsRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

/** S3 멀티파트 업로드. 자격 증명은 기본 체인(환경 변수·IAM 역할)을 쓰며 코드에 두지 않는다. */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "s3")
public class S3VideoStorage implements VideoStorage {
    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public S3VideoStorage(@Value("${app.storage.bucket}") String bucket, @Value("${app.storage.region}") String region) {
        this.bucket = bucket;
        this.s3 = S3Client.builder().region(Region.of(region)).build();
        this.presigner = S3Presigner.builder().region(Region.of(region)).build();
    }

    @Override
    public String start(String objectKey, String contentType) {
        return s3.createMultipartUpload(CreateMultipartUploadRequest.builder()
            .bucket(bucket).key(objectKey).contentType(contentType).build()).uploadId();
    }

    @Override
    public String presignPart(String objectKey, String uploadId, int partNumber, int ttlSeconds) {
        UploadPartRequest req = UploadPartRequest.builder()
            .bucket(bucket).key(objectKey).uploadId(uploadId).partNumber(partNumber).build();
        return presigner.presignUploadPart(UploadPartPresignRequest.builder()
            .signatureDuration(Duration.ofSeconds(ttlSeconds)).uploadPartRequest(req).build()).url().toString();
    }

    @Override
    public String presignGet(String objectKey, int ttlSeconds) {
        GetObjectRequest req = GetObjectRequest.builder().bucket(bucket).key(objectKey).build();
        return presigner.presignGetObject(GetObjectPresignRequest.builder()
            .signatureDuration(Duration.ofSeconds(ttlSeconds)).getObjectRequest(req).build()).url().toString();
    }

    @Override
    public void complete(String objectKey, String uploadId, List<Part> parts) {
        List<CompletedPart> completed = parts.stream()
            .sorted(Comparator.comparingInt(Part::partNumber))
            .map(p -> CompletedPart.builder().partNumber(p.partNumber()).eTag(p.etag()).build()).toList();
        try {
            s3.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                .bucket(bucket).key(objectKey).uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(completed).build()).build());
        } catch (S3Exception e) {
            if (e.awsErrorDetails() != null && "InvalidPart".equals(e.awsErrorDetails().errorCode())) {
                throw new EtagMismatchException(e.getMessage());
            }
            throw e;
        }
    }

    @Override
    public List<Part> listParts(String objectKey, String uploadId) {
        return s3.listPartsPaginator(ListPartsRequest.builder().bucket(bucket).key(objectKey).uploadId(uploadId).build()).parts().stream()
            .map(p -> new Part(p.partNumber(), p.eTag())).toList();
    }

    @Override
    public void abort(String objectKey, String uploadId) {
        s3.abortMultipartUpload(AbortMultipartUploadRequest.builder()
            .bucket(bucket).key(objectKey).uploadId(uploadId).build());
    }

    @Override
    public void put(String objectKey, String contentType, byte[] bytes) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(objectKey).contentType(contentType).build(), RequestBody.fromBytes(bytes));
    }

    @Override
    public void delete(String objectKey) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
    }

    @Override
    public void deletePrefix(String prefix) {
        s3.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build()).contents()
            .forEach(o -> delete(o.key()));
    }
}
