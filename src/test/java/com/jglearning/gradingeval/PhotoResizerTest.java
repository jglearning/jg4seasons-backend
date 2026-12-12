package com.jglearning.gradingeval;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PhotoResizerTest {

    @Test
    void 긴_변이_1600보다_크면_1600으로_줄인_JPEG() throws IOException {
        byte[] big = jpeg(2576, 1932);

        PhotoResizer.Prepared prepared = PhotoResizer.prepare(big, "a.jpg", Resize.R1600);

        BufferedImage out = ImageIO.read(new ByteArrayInputStream(prepared.bytes()));
        assertThat(out.getWidth()).isEqualTo(1600);
        assertThat(out.getHeight()).isEqualTo(1200);
        assertThat(prepared.mediaType()).isEqualTo("image/jpeg");
        assertThat(prepared.resized()).isTrue();
    }

    @Test
    void 세로_사진도_긴_변_기준() throws IOException {
        PhotoResizer.Prepared prepared = PhotoResizer.prepare(jpeg(1512, 2016), "a.jpg", Resize.R1600);

        BufferedImage out = ImageIO.read(new ByteArrayInputStream(prepared.bytes()));
        assertThat(out.getWidth()).isEqualTo(1200);
        assertThat(out.getHeight()).isEqualTo(1600);
    }

    @Test
    void 긴_변_1600_이하는_원본_바이트_그대로() throws IOException {
        byte[] small = jpeg(1600, 1200);

        PhotoResizer.Prepared prepared = PhotoResizer.prepare(small, "a.jpg", Resize.R1600);

        assertThat(prepared.bytes()).isEqualTo(small);
        assertThat(prepared.resized()).isFalse();
    }

    @Test
    void resize_none은_언제나_원본_바이트() throws IOException {
        byte[] big = jpeg(2576, 1932);

        PhotoResizer.Prepared prepared = PhotoResizer.prepare(big, "a.JPG", Resize.NONE);

        assertThat(prepared.bytes()).isEqualTo(big);
        assertThat(prepared.mediaType()).isEqualTo("image/jpeg");
    }

    @Test
    void png는_원본이면_png로_보낸다() throws IOException {
        PhotoResizer.Prepared prepared = PhotoResizer.prepare(new byte[] {1, 2}, "a.png", Resize.NONE);

        assertThat(prepared.mediaType()).isEqualTo("image/png");
    }

    private static byte[] jpeg(int w, int h) throws IOException {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return out.toByteArray();
    }
}
