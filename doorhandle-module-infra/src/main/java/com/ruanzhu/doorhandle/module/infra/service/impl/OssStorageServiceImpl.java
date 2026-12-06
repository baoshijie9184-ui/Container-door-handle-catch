package com.ruanzhu.doorhandle.module.infra.service.impl;

import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.common.utils.BinaryUtil;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.ListObjectsRequest;
import com.aliyun.oss.model.MatchMode;
import com.aliyun.oss.model.OSSObjectSummary;
import com.aliyun.oss.model.ObjectListing;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PolicyConditions;
import com.aliyun.oss.model.PutObjectRequest;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.infra.config.properties.OssProperties;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import com.ruanzhu.doorhandle.module.infra.service.OssPreviewStorage;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;

@Service
@RequiredArgsConstructor
@Slf4j
public class OssStorageServiceImpl implements OssStorageService {

    private final OssProperties ossProperties;
    private final OssPreviewStorage previews;
    private OSS ossClient;
    private OSS approvedWriteClient;
    private final java.util.concurrent.ConcurrentMap<String,Boolean> ownerFolders=new java.util.concurrent.ConcurrentHashMap<>();

    @Override public void ensureOwnerFolders(String archiveKey) {
        var parts=archiveKey.split("/",5);
        if (parts.length<5 || !"CDHC".equals(parts[0])
                || !(("主管".equals(parts[1]) && parts[2].matches("SUP-[0-9]{3}"))
                || ("员工".equals(parts[1]) && parts[2].matches("DET-[0-9]{3}")))
                || !java.util.Set.of("SC","JC","FJ","JY").contains(parts[3])) return;
        String owner="CDHC/"+parts[1]+"/"+parts[2]+"/";
        ownerFolders.computeIfAbsent(owner,folder->{
            for (String stage:java.util.List.of("SC","JC","FJ")) {
                String key=folder+stage+"/";
                ensureWritable(key);
                var metadata=new ObjectMetadata();
                metadata.setContentLength(0);metadata.setHeader("x-oss-forbid-overwrite","true");
                try {
                    getClient().putObject(new PutObjectRequest(getBucketName(),key,InputStream.nullInputStream(),metadata));
                } catch (com.aliyun.oss.OSSException failure) {
                    if (!"FileAlreadyExists".equals(failure.getErrorCode()) || getClient().getObjectMetadata(getBucketName(),key).getContentLength()!=0) throw failure;
                }
            }
            return true;
        });
    }

    @Override
    public URL generatePutUrl(String objectKey, String contentType, Duration duration) {
        ensureWritable(objectKey);
        GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(
                ossProperties.getBucketName(),
                objectKey,
                HttpMethod.PUT
        );
        request.setExpiration(new Date(System.currentTimeMillis() + duration.toMillis()));
        if (org.springframework.util.StringUtils.hasText(contentType)) {
            request.setContentType(contentType);
        }
        URL url = getClient().generatePresignedUrl(request);
        log.info("OSS upload authorization issued, contentType={}",contentType);
        return url;
    }

    @Override
    public PostPolicy generatePostPolicy(String keyPrefix, long maxBytes, Duration duration) {
        ensureWritable(keyPrefix);
        if (!StringUtils.hasText(keyPrefix) || !keyPrefix.endsWith("/") || maxBytes < 1) {
            throw new IllegalArgumentException("OSS PostObject 目录前缀或大小上限无效");
        }
        long ttlMillis = duration == null ? Duration.ofMinutes(30).toMillis() : Math.max(duration.toMillis(), 60_000L);
        long expireMillis = System.currentTimeMillis() + ttlMillis;
        Date expiration = new Date(expireMillis);

        PolicyConditions policyConds = new PolicyConditions();
        policyConds.addConditionItem(PolicyConditions.COND_CONTENT_LENGTH_RANGE, 1L, maxBytes);
        policyConds.addConditionItem(MatchMode.StartWith, PolicyConditions.COND_KEY, keyPrefix);
        policyConds.addConditionItem("success_action_status", "200");

        String postPolicy = getClient().generatePostPolicy(expiration, policyConds);
        String encodedPolicy = BinaryUtil.toBase64String(postPolicy.getBytes(StandardCharsets.UTF_8));
        String postSignature = getClient().calculatePostSignature(postPolicy);
        String host = buildPostHost();
        log.info("OSS PostObject single-signature policy issued: dir={}, maxBytes={}, expireEpochSec={}",
                keyPrefix, maxBytes, expireMillis / 1000L);
        return new PostPolicy(
                host,
                "/oss-upload/",
                keyPrefix,
                ossProperties.getAccessKeyId(),
                encodedPolicy,
                postSignature,
                "200",
                expireMillis / 1000L,
                maxBytes
        );
    }

    private String buildPostHost() {
        String raw = ossProperties.getEndpoint().trim();
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            raw = "https://" + raw;
        }
        URI uri = URI.create(raw);
        String scheme = uri.getScheme() == null ? "https" : uri.getScheme();
        String endpointHost = uri.getHost();
        String bucket = ossProperties.getBucketName().trim();
        String bucketHost = endpointHost.startsWith(bucket + ".") ? endpointHost : bucket + "." + endpointHost;
        int port = uri.getPort();
        return port > 0 ? (scheme + "://" + bucketHost + ":" + port) : (scheme + "://" + bucketHost);
    }

    @Override
    public URL generateGetUrl(String objectKey, Duration duration) {
        return previews.sign(objectKey, duration);
    }

    @Override public boolean isPreviewConfigured() { return previews.configured(); }

    @Override
    public String getBucketName() {
        return ossProperties.getBucketName();
    }

    @Override
    public String normalizeBasePrefix() {
        String prefix = StringUtils.hasText(ossProperties.getBasePrefix()) ? ossProperties.getBasePrefix().trim() : "detection";
        prefix = prefix.replace("\\", "/");
        prefix = prefix.replaceAll("^/+", "");
        prefix = prefix.replaceAll("/+$", "");
        return prefix;
    }

    @Override
    public boolean isConfigured() {
        return StringUtils.hasText(ossProperties.getEndpoint())
                && StringUtils.hasText(ossProperties.getBucketName())
                && StringUtils.hasText(ossProperties.getAccessKeyId())
                && StringUtils.hasText(ossProperties.getAccessKeySecret());
    }

    @Override
    public void putObject(String objectKey, InputStream content, long contentLength, String contentType) {
        ensureWritable(objectKey);
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(contentLength);
        if (org.springframework.util.StringUtils.hasText(contentType)) {
            metadata.setContentType(contentType);
        }
        PutObjectRequest request = new PutObjectRequest(ossProperties.getBucketName(), objectKey, content, metadata);
        getClient().putObject(request);
    }
    @Override
    public boolean copyObject(String sourceKey, String targetKey) {
        if (!isConfigured() || !StringUtils.hasText(sourceKey) || !StringUtils.hasText(targetKey)) return false;
        ensureWritable(targetKey);
        getClient().copyObject(ossProperties.getBucketName(), sourceKey, ossProperties.getBucketName(), targetKey);
        return true;
    }
    @Override public long objectSize(String objectKey) {
        ensureWritable(objectKey);
        try { return approvedWriteClient().getObjectMetadata(ossProperties.getBucketName(),objectKey).getContentLength(); }
        catch(com.aliyun.oss.OSSException error){throw new BusinessException("原图尚未上传完成或暂时无法核对，请续传后重试");}
    }
    @Override public java.util.Map<String, Long> listObjectSizes(String prefix) {
        if (!isConfigured() || !StringUtils.hasText(prefix)) return null;
        ensureWritable(prefix);
        java.util.Map<String, Long> sizes = new java.util.HashMap<>();
        String marker = null;
        try {
            for (int page = 0; page < 20; page++) {
                ListObjectsRequest req = new ListObjectsRequest(ossProperties.getBucketName())
                        .withPrefix(prefix)
                        .withMaxKeys(1000);
                if (marker != null) req.withMarker(marker);
                ObjectListing listing = approvedWriteClient().listObjects(req);
                for (OSSObjectSummary summary : listing.getObjectSummaries()) {
                    sizes.put(summary.getKey(), summary.getSize());
                }
                if (!listing.isTruncated() || listing.getNextMarker() == null) break;
                marker = listing.getNextMarker();
            }
            return sizes;
        } catch (com.aliyun.oss.OSSException error) {
            throw new BusinessException("原图尚未上传完成或暂时无法核对，请续传后重试");
        }
    }
    @Override public ObjectSizeListing listObjectSizeSnapshot(String prefix) {
        var sizes = listObjectSizes(prefix);
        return sizes == null ? null : new ObjectSizeListing(sizes);
    }
    @Override public byte[] readObject(String objectKey,long maxBytes){
        if(objectKey==null||objectKey.isBlank()||objectKey.length()>1024||objectKey.chars().anyMatch(Character::isISOControl)||maxBytes<1||maxBytes>26214400)throw new IllegalArgumentException("对象读取范围无效");
        try(var object=previews.open(objectKey,false)){
            if(object.getObjectMetadata().getContentLength()<1||object.getObjectMetadata().getContentLength()>maxBytes){object.forcedClose();throw new BusinessException("图片大小超出读取限制");}
            byte[] bytes=object.getObjectContent().readNBytes(Math.toIntExact(maxBytes+1));
            if(bytes.length<1||bytes.length>maxBytes||bytes.length!=object.getObjectMetadata().getContentLength())throw new BusinessException("图片长度无法核对");return bytes;
        }catch(java.io.IOException error){throw new BusinessException("业务图片内容暂不可读取");}
    }
    @Override public PutReceipt putApprovedObject(String objectKey,InputStream content,long contentLength,String contentType,String commandId,String fileId,String sha256){
        ensureWritable(objectKey);
        if(objectKey==null||objectKey.isBlank()||objectKey.length()>1024||objectKey.chars().anyMatch(Character::isISOControl)||contentLength<1||contentLength>26214400||commandId==null||!commandId.matches("[a-f0-9-]{36}")||fileId==null||!fileId.matches("[a-f0-9-]{36}")||sha256==null||!sha256.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("批准上传参数无效");
        var metadata=new ObjectMetadata();metadata.setContentLength(contentLength);metadata.setContentType(contentType);
        metadata.setHeader("x-oss-forbid-overwrite","true");metadata.addUserMetadata("doorhandle-command",commandId);metadata.addUserMetadata("doorhandle-file",fileId);metadata.addUserMetadata("doorhandle-sha256",sha256);
        var result=approvedWriteClient().putObject(new PutObjectRequest(ossProperties.getBucketName(),objectKey,content,metadata));
        if(result==null)throw new BusinessException("批准上传没有可核实回执");return new PutReceipt(result.getETag(),result.getVersionId(),result.getRequestId());
    }
    @Override public ApprovedObject inspectApprovedObject(String objectKey,long maxBytes){
        ensureConfigured();if(objectKey==null||objectKey.isBlank()||objectKey.length()>1024||objectKey.chars().anyMatch(Character::isISOControl)||maxBytes<1||maxBytes>26214400)throw new IllegalArgumentException("对象核对范围无效");
        try(var object=approvedWriteClient().getObject(ossProperties.getBucketName(),objectKey)){
            var metadata=object.getObjectMetadata();long length=metadata.getContentLength();
            if(length<1||length>maxBytes){object.forcedClose();return new ApprovedObject("MISMATCH",length,null,null,null,null,null,null,null,object.getRequestId());}
            byte[] bytes=object.getObjectContent().readNBytes(Math.toIntExact(maxBytes+1));
            if(bytes.length!=length||bytes.length>maxBytes)throw new BusinessException("对象内容读取未完成");
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
            var custom=metadata.getUserMetadata();return new ApprovedObject("READ",length,digest,metadata.getContentType(),custom.get("doorhandle-command"),custom.get("doorhandle-file"),custom.get("doorhandle-sha256"),metadata.getETag(),metadata.getVersionId(),object.getRequestId());
        }catch(com.aliyun.oss.OSSException error){if("NoSuchKey".equals(error.getErrorCode()))return new ApprovedObject("MISSING",0,null,null,null,null,null,null,null,null);throw new BusinessException("对象核对暂不可用");}
        catch(java.io.IOException|java.security.NoSuchAlgorithmException error){throw new BusinessException("对象内容核对未完成");}
    }
    private synchronized OSS approvedWriteClient(){
        if(approvedWriteClient==null){var config=connection();config.setMaxErrorRetry(0);config.setConnectionTimeout(5000);config.setConnectionRequestTimeout(5000);config.setSocketTimeout(15000);config.setRequestTimeoutEnabled(true);config.setRequestTimeout(60000);
            approvedWriteClient=new OSSClientBuilder().build(ossProperties.getEndpoint(),ossProperties.getAccessKeyId(),ossProperties.getAccessKeySecret(),config);
        }return approvedWriteClient;
    }

    @PreDestroy
    public void shutdown() {
        if (ossClient != null) {
            ossClient.shutdown();
        }
        if(approvedWriteClient!=null)approvedWriteClient.shutdown();
    }

    private void ensureWritable(String key) {
        ensureConfigured();
        String prefix=ossProperties.getWritePrefix();
        if (StringUtils.hasText(prefix) && (key == null || !key.startsWith(prefix) || !prefix.endsWith("/")
                || java.util.Arrays.stream(key.split("/")).anyMatch(part -> part.equals("..") || part.equals("."))))
            throw new BusinessException(403, "当前环境仅允许写入已配置的上传目录");
    }

    private com.aliyun.oss.ClientBuilderConfiguration connection() {
        var config=new com.aliyun.oss.ClientBuilderConfiguration();
        if(StringUtils.hasText(ossProperties.getProxyHost())){
            config.setProxyHost(ossProperties.getProxyHost());
            config.setProxyPort(ossProperties.getProxyPort());
        }
        return config;
    }

    private void ensureConfigured() {
        if (!isConfigured()) {
            throw new BusinessException("阿里云 OSS 配置不完整，无法生成上传或预览地址");
        }
    }

    private synchronized OSS getClient() {
        if (ossClient == null) {
            ossClient = new OSSClientBuilder().build(
                    ossProperties.getEndpoint(),
                    ossProperties.getAccessKeyId(),
                    ossProperties.getAccessKeySecret(), connection()
            );
        }
        return ossClient;
    }
}
