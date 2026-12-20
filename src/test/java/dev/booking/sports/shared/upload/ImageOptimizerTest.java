package dev.booking.sports.shared.upload;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import javax.imageio.IIOImage;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ImageOptimizerTest {
    private final ImageOptimizer optimizer = new ImageOptimizer();

    @Test void jpegRenditionsPreserveAspectRatioAndSubstantiallyReduceLargePhotos() throws Exception {
        BufferedImage source = new BufferedImage(3000, 2000, BufferedImage.TYPE_INT_RGB);
        for (int y=0; y<2000; y++) for (int x=0; x<3000; x++)
            source.setRGB(x,y, new Color(x%256,y%256,(x+y)%256).getRGB());
        byte[] original;
        var writer = ImageIO.getImageWritersByMIMEType("image/jpeg").next();
        try (var bytes = new ByteArrayOutputStream(); var out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            var parameters = writer.getDefaultWriteParam(); parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            parameters.setCompressionQuality(1f); writer.write(null,new IIOImage(source,null,null),parameters);
            out.flush(); original=bytes.toByteArray();
        } finally { writer.dispose(); }
        var variants = optimizer.optimize(source, original, "image/jpeg", "assets/photo.jpg");
        assertThat(variants).containsOnlyKeys("thumbnail","card","detail");
        assertThat(variants.get("thumbnail").metadata().width()).isEqualTo(400);
        assertThat(variants.get("card").metadata().width()).isEqualTo(800);
        assertThat(variants.get("detail").metadata().width()).isEqualTo(1600);
        for (var variant : variants.values()) {
            var decoded = ImageIO.read(new ByteArrayInputStream(variant.bytes()));
            assertThat(decoded.getWidth()).isEqualTo(variant.metadata().width());
            assertThat(decoded.getHeight()).isEqualTo(variant.metadata().height());
            assertThat((double) decoded.getWidth()/decoded.getHeight()).isCloseTo(1.5, within(0.01));
            assertThat(variant.metadata().sizeBytes()).isEqualTo(variant.bytes().length);
        }
        assertThat(variants.get("detail").bytes().length).isLessThan(original.length / 2);
    }

    @Test void transparentPngStaysTransparentAndPortraitDimensionsAreBounded() throws Exception {
        var source = new BufferedImage(1000,2000,BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0,0,0);
        byte[] png = encode(source,"png");
        var variants = optimizer.optimize(source,png,"image/png","assets/portrait.png");
        assertThat(variants.get("thumbnail").metadata().width()).isEqualTo(200);
        assertThat(variants.get("thumbnail").metadata().height()).isEqualTo(400);
        assertThat(variants.get("detail").metadata().height()).isEqualTo(1600);
        for (var variant : variants.values()) {
            var decoded=ImageIO.read(new ByteArrayInputStream(variant.bytes()));
            assertThat(decoded.getColorModel().hasAlpha()).isTrue();
            assertThat(decoded.getRGB(0,0) >>> 24).isZero();
        }
    }

    @Test void smallImagesAreNeverUpscaledAndShareOneRendition() throws Exception {
        var source = new BufferedImage(100,60,BufferedImage.TYPE_INT_RGB);
        var variants=optimizer.optimize(source,encode(source,"png"),"image/png","assets/small.png");
        assertThat(variants.values().stream().map(v -> v.metadata().key()).distinct()).hasSize(1);
        assertThat(variants.get("detail").metadata().width()).isEqualTo(100);
        assertThat(variants.get("detail").metadata().height()).isEqualTo(60);
    }

    @Test void allExifOrientationsProduceCorrectPixelsAndDimensions() throws Exception {
        var source = new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB);
        int[] colors = {Color.RED.getRGB(),Color.GREEN.getRGB(),Color.BLUE.getRGB(),
                Color.CYAN.getRGB(),Color.MAGENTA.getRGB(),Color.YELLOW.getRGB()};
        source.setRGB(0,0,3,2,colors,0,3);
        int[][] expected={{0,1,2,3,4,5},{2,1,0,5,4,3},{5,4,3,2,1,0},{3,4,5,0,1,2},
                {0,3,1,4,2,5},{3,0,4,1,5,2},{5,2,4,1,3,0},{2,5,1,4,0,3}};
        for (int orientation=1; orientation<=8; orientation++) {
            byte[] exif=exif(orientation);
            assertThat(JpegOrientation.read(exif)).isEqualTo(orientation);
            var variant=optimizer.optimize(source,orientation == 1 ? encode(source,"png") : exif,"image/png","assets/exif.png").get("detail");
            var decoded=ImageIO.read(new ByteArrayInputStream(variant.bytes()));
            assertThat(decoded.getWidth()).isEqualTo(orientation>=5 ? 2 : 3);
            int[] pixels=decoded.getRGB(0,0,decoded.getWidth(),decoded.getHeight(),null,0,decoded.getWidth());
            for(int i=0;i<pixels.length;i++) assertThat(pixels[i]).isEqualTo(colors[expected[orientation-1][i]]);
        }
    }

    @Test void truncatedAndMalformedOptionalExifIsIgnored() {
        for (int size=0;size<exif(6).length;size++) {
            assertThatCode(() -> JpegOrientation.read(new byte[0])).doesNotThrowAnyException();
            assertThat(JpegOrientation.read(java.util.Arrays.copyOf(exif(6),size))).isEqualTo(1);
        }
        byte[] malformed=exif(6); malformed[17]=(byte)255;
        assertThat(JpegOrientation.read(malformed)).isEqualTo(1);
    }

    private byte[] encode(BufferedImage source,String format) throws Exception {
        var out=new ByteArrayOutputStream(); ImageIO.write(source,format,out); return out.toByteArray();
    }
    private byte[] exif(int orientation) {
        return new byte[]{(byte)255,(byte)216,(byte)255,(byte)225,0,34,
            'E','x','i','f',0,0,'I','I',42,0,8,0,0,0,1,0,18,1,3,0,1,0,0,0,
            (byte)orientation,0,0,0,0,0,0,0};
    }
}
