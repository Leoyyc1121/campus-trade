package campus.market;

import campus.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static campus.common.Support.*;

record StoredImage(String imageId, String ownerId, String purpose, String filePath, Instant expiresAt) {
    boolean retained() { return expiresAt == null; }
    boolean expired() { return !retained() && !now().isBefore(expiresAt); }
}

/** 先暂存文件。商品或案件的事务提交后，才永久保留对应引用。 */
@Component
class ImageStore {
    private static final Logger log = LoggerFactory.getLogger(ImageStore.class);
    private final Path root;
    private final MarketMapper mapper;

    ImageStore(@Value("${campus.image-dir:./data/images}") String directory, MarketMapper mapper) throws IOException {
        root = Files.createDirectories(Path.of(directory)).toRealPath();
        if (!Files.isWritable(root)) throw new IOException("图片目录不可写");
        this.mapper = mapper;
    }

    @Transactional
    public String upload(Upload file) {
        String owner = actor();
        field("LISTING".equals(file.purpose()) || "EVIDENCE".equals(file.purpose()), "purpose", "请指定图片用途");
        field(ProductImage.validate(file), "file", "请上传可读取的 JPG 或 PNG 照片，每张不超过 5 MB");
        String imageId = id("I");
        String name = imageId + (file.data()[0] == (byte)0x89 ? ".png" : ".jpg");
        Path target = root.resolve(name);
        try {
            Files.write(target, file.data(), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new BizException("UNAVAILABLE", "文件暂存失败，请重试");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCompletion(int state) {
                if (state == STATUS_ROLLED_BACK) delete(target);
            }
        });
        mapper.stage(new StoredImage(imageId, owner, file.purpose(), name, now().plus(1, ChronoUnit.DAYS)));
        return imageId;
    }

    private Path path(StoredImage meta) {
        Path f = root.resolve(meta.filePath()).normalize();
        require(root.equals(f.getParent()) && !Files.isSymbolicLink(f), "FORBIDDEN", "图片路径不可访问");
        return f;
    }

    ResponseEntity<byte[]> read(String id) {
        StoredImage meta = mapper.image(id, false);
        String viewer = viewer();
        require(meta != null && !meta.expired(), "FORBIDDEN", "图片不可访问");
        if (!meta.ownerId().equals(viewer)) {
            boolean allowed = "EVIDENCE".equals(meta.purpose())
                    ? viewer != null && mapper.evidenceVisible(id, viewer)
                    : mapper.listingVisible(id, viewer, viewer != null && admin());
            require(allowed, "FORBIDDEN", "图片不可访问");
        }
        try {
            byte[] bytes = Files.readAllBytes(path(meta));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .header("X-Content-Type-Options", "nosniff")
                    .contentType(meta.filePath().endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
                    .body(bytes);
        } catch (IOException e) {
            throw new BizException("UNAVAILABLE", "图片暂时无法读取");
        }
    }

    /** 对暂存行按编号加锁，避免两次同时发布、交叉重排或清理时出现悬空引用。 */
    List<ProductImage> claim(String product, String owner, List<String> ids) {
        Set<String> ordered = new TreeSet<>();
        for (String imageId : ids) {
            ListingDraft.text(imageId, "imageIds", 32);
            field(ordered.add(imageId), "imageIds", "不能重复引用同一张照片");
        }
        var byId = new HashMap<String,ProductImage>();
        for (String imageId : ordered) {
            StoredImage meta = mapper.image(imageId, true);
            field(meta != null && !meta.expired() && owner.equals(meta.ownerId()) && "LISTING".equals(meta.purpose()),
                    "imageIds", "请使用本人上传且未过期的实物照片");
            if (meta.retained()) {
                field(product.equals(mapper.imageOwner(imageId)), "imageIds", "实物照片已绑定到其他商品");
            } else {
                mapper.retain(imageId);
            }
            try {
                Path f = path(meta);
                field(Files.size(f) <= Upload.MAX_BYTES && ProductImage.validate(new Upload(Files.readAllBytes(f), "LISTING")),
                        "imageIds", "图片无法读取，请重新上传");
            } catch (IOException e) {
                throw new BizException("UNAVAILABLE", "图片暂时无法读取");
            }
            var row = new ProductImage();
            row.imageId = imageId;
            row.productId = product;
            row.uri = "/api/v1/images/" + imageId;
            byId.put(imageId, row);
        }
        var list = new ArrayList<ProductImage>();
        for (String id : ids) {
            ProductImage row = byId.get(id);
            row.reorder(list.size() + 1);
            list.add(row);
        }
        return list;
    }

    String capture(String actor, String imageId) {
        StoredImage meta = mapper.image(imageId, true);
        if (meta == null || meta.retained() || meta.expired() || !actor.equals(meta.ownerId())
                || !"EVIDENCE".equals(meta.purpose()) || !Files.isRegularFile(path(meta))) return null;
        mapper.retain(imageId);
        return imageId;
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    @Transactional
    public void cleanExpired() {
        List<StoredImage> expired = mapper.expired();
        for (StoredImage row : expired) mapper.removeUpload(row.imageId());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCommit() { expired.forEach(row -> delete(path(row))); }
        });
    }

    private void delete(Path target) {
        try { Files.deleteIfExists(target); }
        catch (IOException e) { log.warn("暂存图片未回收 {}", target.getFileName()); }
    }
}
