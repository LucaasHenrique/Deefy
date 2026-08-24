package br.com.deefy.service.impl;

import br.com.deefy.exception.ProfilePhotoStorageException;
import br.com.deefy.service.CatalogStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class SupabaseCatalogStorageService implements CatalogStorageService {

    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/gif"
    );

    private static final Set<String> ALLOWED_AUDIO_TYPES = Set.of(
            "audio/mpeg",
            "audio/mp3",
            "audio/wav",
            "audio/x-wav",
            "audio/ogg",
            "audio/webm",
            "audio/flac",
            "audio/x-flac"
    );

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final String projectUrl;
    private final String serviceRoleKey;
    private final String publicBaseUrl;
    private final String imageBucket;
    private final S3Client s3Client;
    private final Region s3Region;
    private final String musicS3Bucket;
    private final String musicS3PublicBaseUrl;
    private final long imageMaxSizeBytes;
    private final long audioMaxSizeBytes;

    public SupabaseCatalogStorageService(
            @Value("${supabase.project-url:}") String projectUrl,
            @Value("${supabase.service-role-key:}") String serviceRoleKey,
            @Value("${supabase.storage.public-base-url:}") String publicBaseUrl,
            @Value("${supabase.storage.image-bucket:imagens}") String imageBucket,
            @Value("${supabase.storage.image-max-size-bytes:10485760}") long imageMaxSizeBytes,
            @Value("${supabase.storage.audio-max-size-bytes:52428800}") long audioMaxSizeBytes,
            @Value("${aws.region:us-east-1}") String awsRegion,
            @Value("${aws.access-key-id:}") String awsAccessKeyId,
            @Value("${aws.secret-access-key:}") String awsSecretAccessKey,
            @Value("${storage.music.s3.bucket:}") String musicS3Bucket,
            @Value("${storage.music.s3.public-base-url:}") String musicS3PublicBaseUrl
    ) {
        this(
                projectUrl,
                serviceRoleKey,
                publicBaseUrl,
                imageBucket,
                imageMaxSizeBytes,
                audioMaxSizeBytes,
                createS3Client(normalizeAwsRegion(awsRegion), awsAccessKeyId, awsSecretAccessKey),
                Region.of(normalizeAwsRegion(awsRegion)),
                musicS3Bucket,
                musicS3PublicBaseUrl
        );
    }

    SupabaseCatalogStorageService(
            String projectUrl,
            String serviceRoleKey,
            String publicBaseUrl,
            String imageBucket,
            long imageMaxSizeBytes,
            long audioMaxSizeBytes,
            S3Client s3Client,
            Region s3Region,
            String musicS3Bucket,
            String musicS3PublicBaseUrl
    ) {
        this.projectUrl = stripTrailingSlash(projectUrl);
        this.serviceRoleKey = serviceRoleKey;
        this.publicBaseUrl = stripTrailingSlash(publicBaseUrl);
        this.imageBucket = imageBucket;
        this.imageMaxSizeBytes = imageMaxSizeBytes;
        this.audioMaxSizeBytes = audioMaxSizeBytes;
        this.s3Client = s3Client;
        this.s3Region = s3Region;
        this.musicS3Bucket = musicS3Bucket == null ? "" : musicS3Bucket.trim();
        this.musicS3PublicBaseUrl = stripTrailingSlash(musicS3PublicBaseUrl);
    }

    @Override
    public String uploadImage(MultipartFile file) {
        validateFile(file, ALLOWED_IMAGE_TYPES, imageMaxSizeBytes, "imagem", "JPG, PNG, WEBP ou GIF");
        String contentType = normalizedContentType(file);
        String objectPath = "catalog/images/%s.%s".formatted(UUID.randomUUID(), extensionFor(file, contentType));
        return upload(file, imageBucket, objectPath, contentType);
    }

    @Override
    public String uploadAudio(MultipartFile file) {
        validateFile(file, ALLOWED_AUDIO_TYPES, audioMaxSizeBytes, "áudio", "MP3, WAV, OGG, WEBM ou FLAC");
        String contentType = normalizedContentType(file);
        String objectPath = "catalog/audio/%s.%s".formatted(UUID.randomUUID(), extensionFor(file, contentType));
        return uploadAudioToS3(file, objectPath, contentType);
    }

    private String uploadAudioToS3(MultipartFile file, String objectPath, String contentType) {
        validateAudioStorageConfiguration();

        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(musicS3Bucket)
                    .key(objectPath)
                    .contentType(contentType)
                    .build();

            s3Client.putObject(request, RequestBody.fromBytes(file.getBytes()));
            return buildS3PublicUrl(objectPath);
        } catch (IOException e) {
            throw new ProfilePhotoStorageException("Não foi possível ler o arquivo de áudio enviado.", e);
        } catch (S3Exception e) {
            throw new ProfilePhotoStorageException("Falha ao enviar áudio para o bucket S3.", e);
        }
    }

    private String upload(MultipartFile file, String bucket, String objectPath, String contentType) {
        validateSupabaseConfiguration(bucket);

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("%s/storage/v1/object/%s/%s".formatted(
                            projectUrl,
                            encodePathSegment(bucket),
                            encodePath(objectPath)
                    )))
                    .header("Authorization", "Bearer " + serviceRoleKey)
                    .header("apikey", serviceRoleKey)
                    .header("Content-Type", contentType)
                    .header("x-upsert", "true")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(file.getBytes()))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ProfilePhotoStorageException(
                        "Falha ao enviar arquivo para o Supabase Storage. Status: " + response.statusCode()
                );
            }

            return "%s/%s/%s".formatted(
                    publicBaseUrl,
                    encodePathSegment(bucket),
                    encodePath(objectPath)
            );
        } catch (IOException e) {
            throw new ProfilePhotoStorageException("Não foi possível ler o arquivo enviado.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProfilePhotoStorageException("Upload do arquivo foi interrompido.", e);
        }
    }

    private void validateSupabaseConfiguration(String bucket) {
        if (projectUrl.isBlank() || serviceRoleKey.isBlank() || publicBaseUrl.isBlank() || bucket.isBlank()) {
            throw new ProfilePhotoStorageException("Storage do catálogo não está configurado no ambiente.");
        }
    }

    private void validateAudioStorageConfiguration() {
        if (musicS3Bucket == null || musicS3Bucket.isBlank()) {
            throw new ProfilePhotoStorageException("Storage de áudio não está configurado no ambiente.");
        }
    }

    private void validateFile(MultipartFile file, Set<String> allowedTypes, long maxSizeBytes, String label, String allowedText) {
        if (file == null || file.isEmpty()) {
            throw new ProfilePhotoStorageException("Envie um arquivo de " + label + ".");
        }

        if (file.getSize() > maxSizeBytes) {
            long maxMb = Math.max(1, maxSizeBytes / 1024 / 1024);
            throw new ProfilePhotoStorageException("O arquivo de " + label + " deve ter no máximo " + maxMb + " MB.");
        }

        String contentType = file.getContentType();
        if (contentType == null || !allowedTypes.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new ProfilePhotoStorageException("Formato inválido. Use " + allowedText + ".");
        }
    }

    private String normalizedContentType(MultipartFile file) {
        return file.getContentType().toLowerCase(Locale.ROOT);
    }

    private String extensionFor(MultipartFile file, String contentType) {
        String originalName = file.getOriginalFilename();
        if (originalName != null && originalName.contains(".")) {
            String extension = originalName.substring(originalName.lastIndexOf('.') + 1)
                    .toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]", "");
            if (!extension.isBlank()) {
                return extension;
            }
        }

        return switch (contentType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            case "audio/mpeg", "audio/mp3" -> "mp3";
            case "audio/wav", "audio/x-wav" -> "wav";
            case "audio/ogg" -> "ogg";
            case "audio/webm" -> "webm";
            case "audio/flac", "audio/x-flac" -> "flac";
            default -> "bin";
        };
    }

    private String encodePath(String path) {
        String normalized = path.replace("\\", "/").replaceAll("^/+", "").replaceAll("/+", "/");
        String[] segments = normalized.split("/");
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) encoded.append("/");
            encoded.append(encodePathSegment(segments[i]));
        }
        return encoded.toString();
    }

    private String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String stripTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("/+$", "");
    }

    private String buildS3PublicUrl(String objectPath) {
        String baseUrl = musicS3PublicBaseUrl;
        if (baseUrl.isBlank()) {
            baseUrl = "https://%s.s3.%s.amazonaws.com".formatted(musicS3Bucket, s3Region.id());
        }
        return "%s/%s".formatted(baseUrl, encodePath(objectPath));
    }

    private static S3Client createS3Client(String awsRegion, String awsAccessKeyId, String awsSecretAccessKey) {
        String accessKeyId = awsAccessKeyId == null ? "" : awsAccessKeyId;
        String secretAccessKey = awsSecretAccessKey == null ? "" : awsSecretAccessKey;
        var builder = S3Client.builder().region(Region.of(awsRegion));
        if (!accessKeyId.isBlank() && !secretAccessKey.isBlank()) {
            builder.credentialsProvider(
                    StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secretAccessKey))
            );
        } else {
            builder.credentialsProvider(DefaultCredentialsProvider.create());
        }
        return builder.build();
    }

    private static String normalizeAwsRegion(String awsRegion) {
        if (awsRegion == null || awsRegion.isBlank()) {
            return "us-east-1";
        }
        return awsRegion.trim();
    }
}
