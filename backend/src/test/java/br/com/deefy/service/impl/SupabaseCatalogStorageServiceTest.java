package br.com.deefy.service.impl;

import br.com.deefy.exception.ProfilePhotoStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SupabaseCatalogStorageServiceTest {

    @Mock
    private S3Client s3Client;

    @Mock
    private MultipartFile multipartFile;

    @Test
    void uploadAudio_UsesS3BucketAndReturnsPublicUrl() throws IOException {
        when(multipartFile.isEmpty()).thenReturn(false);
        when(multipartFile.getSize()).thenReturn(1024L);
        when(multipartFile.getContentType()).thenReturn("audio/mpeg");
        when(multipartFile.getOriginalFilename()).thenReturn("teste.mp3");
        when(multipartFile.getBytes()).thenReturn(new byte[]{1, 2, 3});

        SupabaseCatalogStorageService service = new SupabaseCatalogStorageService(
                "", "", "", "imagens", 10485760L, 52428800L,
                s3Client, Region.US_EAST_1, "musicas-s3", "https://cdn.deefy.com/audio"
        );

        String result = service.uploadAudio(multipartFile);

        ArgumentCaptor<PutObjectRequest> requestCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(requestCaptor.capture(), any(RequestBody.class));

        PutObjectRequest request = requestCaptor.getValue();
        assertEquals("musicas-s3", request.bucket());
        assertEquals("audio/mpeg", request.contentType());
        assertTrue(request.key().startsWith("catalog/audio/"));
        assertTrue(request.key().endsWith(".mp3"));
        assertEquals("https://cdn.deefy.com/audio/" + request.key(), result);
    }

    @Test
    void uploadAudio_WithoutS3Bucket_ThrowsException() {
        when(multipartFile.isEmpty()).thenReturn(false);
        when(multipartFile.getSize()).thenReturn(1024L);
        when(multipartFile.getContentType()).thenReturn("audio/mpeg");

        SupabaseCatalogStorageService service = new SupabaseCatalogStorageService(
                "", "", "", "imagens", 10485760L, 52428800L,
                s3Client, Region.US_EAST_1, "", ""
        );

        ProfilePhotoStorageException ex = assertThrows(
                ProfilePhotoStorageException.class,
                () -> service.uploadAudio(multipartFile)
        );

        assertEquals("Storage de áudio não está configurado no ambiente.", ex.getMessage());
        verifyNoInteractions(s3Client);
    }
}
