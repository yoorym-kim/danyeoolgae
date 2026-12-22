package com.danyeoolgae.infra.storage;

import java.util.List;

/** 영상 저장소(S3 멀티파트). 운영은 S3, 로컬·테스트는 가짜 구현을 쓴다. */
public interface VideoStorage {
    record Part(int partNumber, String etag) {}

    /** 멀티파트 업로드를 시작하고 uploadId를 돌려준다. */
    String start(String objectKey, String contentType);

    /** 파트 하나를 올릴 presigned URL. 같은 번호를 다시 요청하면 새 URL이며 업로드는 덮어쓰기다. */
    String presignPart(String objectKey, String uploadId, int partNumber, int ttlSeconds);

    /** 읽기용 presigned URL(트랙 썸네일). */
    String presignGet(String objectKey, int ttlSeconds);

    /** 완료. 파트 ETag가 맞지 않으면 {@link EtagMismatchException}. */
    void complete(String objectKey, String uploadId, List<Part> parts);

    /** 진행 중인 업로드를 중단하고 올라간 파트를 정리한다. */
    void abort(String objectKey, String uploadId);
}
