package it.rolaconsulting.claims.review;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * Documents as images for a vision model: PDF pages rendered at 150 dpi (first two pages), images as they are.
 * Adapted from another project.
 */
final class DocumentImages {

    static final int MAX_PDF_PAGES = 2;
    private static final float PDF_DPI = 150;

    private DocumentImages() {
    }

    static List<Media> render(String contentType, byte[] content) throws IOException {
        return switch (contentType) {
            case "application/pdf" -> pdf(content);
            case "image/png", "image/jpeg" -> List.of(media(MimeType.valueOf(contentType), content));
            default -> throw new IllegalArgumentException("Unsupported document type " + contentType);
        };
    }

    private static List<Media> pdf(byte[] content) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(content)) {
            var renderer = new PDFRenderer(pdf);
            List<Media> pages = new ArrayList<>();
            for (int page = 0; page < Math.min(pdf.getNumberOfPages(), MAX_PDF_PAGES); page++) {
                pages.add(png(renderer.renderImageWithDPI(page, PDF_DPI, ImageType.RGB)));
            }
            return pages;
        }
    }

    private static Media png(BufferedImage image) {
        var bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return media(MimeTypeUtils.IMAGE_PNG, bytes.toByteArray());
    }

    private static Media media(MimeType type, byte[] content) {
        return new Media(type, new ByteArrayResource(content));
    }
}
