package campus.market;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import static campus.common.Support.*;

class ProductImage {
    String imageId, productId, uri;
    int position;

    private static final byte[] JPEG_END = {(byte)0xff, (byte)0xd9};
    private static final byte[] PNG_END = {0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte)0xae, 0x42, 0x60, (byte)0x82};

    /** 根据解码器识别格式。文件名、扩展名和浏览器声明的类型均不作为准入依据。 */
    static boolean validate(Upload file) {
        if (file.data() == null || file.data().length > Upload.MAX_BYTES) return false;
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(file.data()))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return false;
            ImageReader reader = readers.next();
            try {
                String type = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(type) && !"PNG".equalsIgnoreCase(type)) return false;
                // ImageIO 对部分截断文件会容错返回图像，另核实 EOI / IEND 结束标志。
                byte[] end = "JPEG".equalsIgnoreCase(type) ? JPEG_END : PNG_END;
                int n = file.data().length;
                if (n < end.length || !Arrays.equals(file.data(), n - end.length, n, end, 0, end.length)) return false;
                reader.setInput(in, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                // 防止尺寸伪造导致解码耗尽堆内存。实体文件保持原始分辨率，不写入抽样图。
                if (w <= 0 || h <= 0 || (long)w * h > 100_000_000 || w > 100_000 || h > 100_000) return false;
                int step = Math.max(1, Math.max(w, h) / 1024);
                var read = reader.getDefaultReadParam();
                read.setSourceSubsampling(step, step, 0, 0);
                BufferedImage image = reader.read(0, read);
                return image != null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    void reorder(int index) {
        field(index >= 1 && index <= 6, "imageIds", "图片次序无效");
        position = index;
    }
}

record Upload(byte[] data, String purpose) {
    static final int MAX_BYTES = 5 * 1024 * 1024;
}
