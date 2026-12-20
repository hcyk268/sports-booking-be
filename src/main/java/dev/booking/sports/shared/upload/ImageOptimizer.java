package dev.booking.sports.shared.upload;

import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;

@Component
public class ImageOptimizer {
    private static final Map<String, Integer> WIDTHS = Map.of("thumbnail", 400, "card", 800, "detail", 1600);
    public record Rendered(ImageVariant metadata, byte[] bytes) {}

    public static String key(String originalKey, String type, String variant) {
        return originalKey + "." + variant + ("image/png".equals(type) ? ".png" : ".jpg");
    }
    public static List<String> keys(String originalKey, String type) {
        return WIDTHS.keySet().stream().map(name -> key(originalKey, type, name)).toList();
    }

    public Map<String, Rendered> optimize(BufferedImage source, byte[] original, String type, String originalKey) {
        int orientation = JpegOrientation.read(original);
        boolean rotated = orientation >= 5;
        int width = rotated ? source.getHeight() : source.getWidth();
        int height = rotated ? source.getWidth() : source.getHeight();
        Map<String, Rendered> result = new LinkedHashMap<>();
        for (String name : List.of("thumbnail", "card", "detail")) {
            // Cap both dimensions, including portrait images; never upscale.
            double scale = Math.min(1d, (double) WIDTHS.get(name) / Math.max(width, height));
            int w = Math.max(1, (int) Math.round(width * scale));
            int h = Math.max(1, (int) Math.round(height * scale));
            Rendered existing = result.values().stream()
                    .filter(item -> item.metadata().width() == w && item.metadata().height() == h).findFirst().orElse(null);
            if (existing != null) { result.put(name, existing); continue; }
            BufferedImage target = new BufferedImage(w, h,
                    source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
            var graphics = target.createGraphics();
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                graphics.scale((double) w / width, (double) h / height);
                graphics.transform(JpegOrientation.transform(orientation, source.getWidth(), source.getHeight()));
                graphics.drawImage(source, 0, 0, null);
            } finally { graphics.dispose(); }
            byte[] bytes = encode(target, type);
            if (scale == 1d && orientation == 1 && original.length < bytes.length) bytes = original;
            result.put(name, new Rendered(new ImageVariant(key(originalKey, type, name), w, h, bytes.length, type), bytes));
            target.flush();
        }
        return Map.copyOf(result);
    }

    private byte[] encode(BufferedImage image, String type) {
        var writers = ImageIO.getImageWritersByMIMEType(type);
        if (!writers.hasNext()) throw new IllegalStateException("No image encoder for " + type);
        var writer = writers.next();
        try (var bytes = new ByteArrayOutputStream(); var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            var parameters = writer.getDefaultWriteParam();
            parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            if ("image/png".equals(type)) {
                parameters.setCompressionType(parameters.getCompressionTypes()[0]);
                parameters.setCompressionQuality(0f); // PNG: lossless, highest compression.
            } else parameters.setCompressionQuality(0.82f);
            writer.write(null, new IIOImage(image, null, null), parameters);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to encode verified image", ex);
        } finally { writer.dispose(); }
    }
}
