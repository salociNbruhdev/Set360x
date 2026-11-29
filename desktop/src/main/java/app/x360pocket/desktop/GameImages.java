package app.x360pocket.desktop;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.swing.ImageIcon;

final class GameImages {
    private GameImages() {}

    static ImageIcon thumbnail(Path header) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(header, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(0x971A);
        }
        if (bytes.length < 0x171A) return null;
        var data = ByteBuffer.wrap(bytes);
        int magic = data.getInt(0);
        if (magic != 0x434F4E20 && magic != 0x4C495645 && magic != 0x50495253) return null;
        ImageIcon title = picture(data, 0x1716, 0x571A);
        return title != null ? title : picture(data, 0x1712, 0x171A);
    }

    private static ImageIcon picture(ByteBuffer data, int lengthOffset, int start) {
        int length = data.getInt(lengthOffset);
        if (length <= 0 || length > 0x4000 || start + length > data.limit()) return null;
        return icon(java.util.Arrays.copyOfRange(data.array(), start, start + length), 152, 110);
    }

    static ImageIcon cover(Path file) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes(8 * 1024 * 1024 + 1);
        }
        ImageIcon result = bytes.length <= 8 * 1024 * 1024 ? icon(bytes, 152, 110) : null;
        if (result == null) throw new IOException("Escolha uma imagem PNG ou JPEG válida, com até 8 MB e 4096 px por lado.");
        return result;
    }

    static ImageIcon icon(byte[] bytes, int width, int height) {
        if (bytes == null || bytes.length < 8) return null;
        boolean png = ByteBuffer.wrap(bytes).getInt(0) == 0x89504E47;
        boolean jpeg = bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8;
        if (!png && !jpeg) return null;
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) return null;
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w < 1 || h < 1 || w > 4096 || h > 4096) return null;
                double factor = Math.min((double) width / w, (double) height / h);
                int resizedW = Math.max(1, (int) Math.round(w * factor));
                int resizedH = Math.max(1, (int) Math.round(h * factor));
                int samples = Math.max(1, (int) Math.floor(1.0 / factor / 2));
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(samples, samples, 0, 0);
                var output = new BufferedImage(resizedW, resizedH, BufferedImage.TYPE_INT_ARGB);
                var painter = output.createGraphics();
                try {
                    painter.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    painter.drawImage(reader.read(0, params), 0, 0, resizedW, resizedH, null);
                } finally {
                    painter.dispose();
                }
                return new ImageIcon(output);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }
}
