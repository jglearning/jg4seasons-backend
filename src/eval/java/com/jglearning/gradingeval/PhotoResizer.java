package com.jglearning.gradingeval;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * 모델에 보낼 사진 준비. 긴 변 1600px 이하는 원본 바이트 그대로(0단계 사진은 이미 프론트가 줄여 올린 바이트라 다시 압축하면 운영보다 한 번 더 압축됨). 그보다 크면 1600px로 줄여
 * JPEG 품질 0.85(프론트 `resizeImage.ts`와 같은 값).
 *
 * <p>ImageIO 보간은 브라우저 축소와 같지 않음(결과 표 문구). EXIF 방향은 보지 않음.
 */
public final class PhotoResizer {

    static final int MAX_SIDE = 1600;
    static final float QUALITY = 0.85f;

    private PhotoResizer() {}

    public record Prepared(byte[] bytes, String mediaType, boolean resized) {}

    public static Prepared prepare(byte[] original, String fileName, Resize mode) {
        String originalType = fileName.toLowerCase(Locale.ROOT).endsWith(".png") ? "image/png" : "image/jpeg";
        if (mode == Resize.NONE) {
            return new Prepared(original, originalType, false);
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(original));
        } catch (IOException e) {
            throw new UncheckedIOException("사진을 읽지 못함: " + fileName, e);
        }
        if (image == null) {
            throw new IllegalArgumentException("이미지로 읽을 수 없는 파일: " + fileName);
        }
        int w = image.getWidth();
        int h = image.getHeight();
        if (Math.max(w, h) <= MAX_SIDE) {
            return new Prepared(original, originalType, false);
        }
        double scale = (double) MAX_SIDE / Math.max(w, h);
        int nw = (int) Math.round(w * scale);
        int nh = (int) Math.round(h * scale);
        BufferedImage scaled = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        var g = scaled.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(image, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return new Prepared(jpeg(scaled), "image/jpeg", true);
    }

    private static byte[] jpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException("JPEG로 쓰지 못함", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
