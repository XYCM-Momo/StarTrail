package com.asterovie.momo.startrail.client.crypto;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class ImageCrypto {
   private static final byte[] MAGIC = new byte[]{77, 77, 65, 80};
   /** 旧格式：明文文件名 + IV + 纯图片密文。 */
   private static final int VERSION_LEGACY = 1;
   /**
    * 新格式：在**加密内容里**多一段元数据（坐标绑定），图片字节跟在它后面。
    *
    * <pre>
    * 明 文：「MMAP」+ 版本(1)=2 + 名字长度(2) + 名字 + IV(16)
    * 密 文：元数据长度(4) + 元数据(UTF-8) + 图片字节
    * 元数据：key=value 换行分隔，目前支持 minX/minZ/maxX/maxZ/world/key
    * </pre>
    *
    * 坐标随图片一起加密，外部看不到；老文件（版本 1）仍能正常解密。
    */
   private static final int VERSION_BOUND = 2;
   private static final int IV_LEN = 16;
   private static final byte[] PNG_MAGIC = new byte[]{-119, 80, 78, 71, 13, 10, 26, 10};
   private static final byte[] JPEG_MAGIC = new byte[]{-1, -40, -1};
   private static final SecureRandom RANDOM = new SecureRandom();

   private ImageCrypto() {
   }

   private static SecretKeySpec deriveKey() {
      try {
         // ⚠️ 冻结常量（来自 MMmap 时期）：.mmap / .startrail 加密文件的密钥种子。
         //    改品牌名时**绝对不要动**这三个片段，否则所有已加密图片都会解不开。
         //    密钥 = SHA-256("MMmap-Xaero-Static-Image-2026") 前 16 字节；
         //    若确需更换，必须同步 tools/waypoint-editor 里的 MMAP_KEY_STR。
         String s1 = "MMmap";
         String s2 = "Xaero";
         String s3 = "Static-Image-2026";
         MessageDigest md = MessageDigest.getInstance("SHA-256");
         byte[] hash = md.digest((s1 + "-" + s2 + "-" + s3).getBytes(StandardCharsets.UTF_8));
         return new SecretKeySpec(Arrays.copyOf(hash, 16), "AES");
      } catch (Exception var5) {
         throw new IllegalStateException("\u65e0\u6cd5\u521d\u59cb\u5316 AES \u5bc6\u94a5", var5);
      }
   }

   public static byte[] encrypt(byte[] pngBytes, String originalFileName) {
      return encrypt(pngBytes, originalFileName, null);
   }

   /**
    * 加密图片，并把坐标绑定信息**一起加密**进文件里。
    *
    * @param pngBytes         原始图片字节
    * @param originalFileName 原文件名（明文头部，用于识别）
    * @param meta             坐标绑定信息；传 null 则退化为旧格式（版本 1）
    */
   public static byte[] encrypt(byte[] pngBytes, String originalFileName, ImageBoundMeta meta) {
      try {
         byte[] iv = new byte[16];
         RANDOM.nextBytes(iv);
         Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
         cipher.init(1, deriveKey(), new IvParameterSpec(iv));

         byte[] payload;
         int version;
         if (meta != null && !meta.isEmpty()) {
            // 密文内容 = [元数据长度(4)][元数据][图片字节]
            byte[] metaBytes = meta.toBytes();
            ByteArrayOutputStream body = new ByteArrayOutputStream(metaBytes.length + pngBytes.length + 4);
            body.write(metaBytes.length >>> 24 & 0xFF);
            body.write(metaBytes.length >>> 16 & 0xFF);
            body.write(metaBytes.length >>> 8 & 0xFF);
            body.write(metaBytes.length & 0xFF);
            body.write(metaBytes);
            body.write(pngBytes);
            payload = body.toByteArray();
            version = VERSION_BOUND;
         } else {
            payload = pngBytes;
            version = VERSION_LEGACY;
         }

         byte[] encrypted = cipher.doFinal(payload);
         byte[] nameBytes = originalFileName.getBytes(StandardCharsets.UTF_8);
         if (nameBytes.length > 65535) {
            throw new IllegalArgumentException("\u6587\u4ef6\u540d\u8fc7\u957f: " + originalFileName);
         }

         ByteArrayOutputStream out = new ByteArrayOutputStream(encrypted.length + 32);
         out.write(MAGIC);
         out.write(version);
         out.write(nameBytes.length >> 8 & 0xFF);
         out.write(nameBytes.length & 0xFF);
         out.write(nameBytes);
         out.write(iv);
         out.write(encrypted);
         return out.toByteArray();
      } catch (IllegalArgumentException var7) {
         throw var7;
      } catch (Exception var8) {
         throw new IllegalStateException("\u56fe\u7247\u52a0\u5bc6\u5931\u8d25: " + originalFileName, var8);
      }
   }

   public static byte[] maybeDecrypt(byte[] fileBytes) {
      if (fileBytes != null && fileBytes.length >= MAGIC.length) {
         for (int i = 0; i < MAGIC.length; i++) {
            if (fileBytes[i] != MAGIC[i]) {
               return fileBytes;
            }
         }

         return decrypt(fileBytes);
      } else {
         return fileBytes;
      }
   }

   public static byte[] decrypt(byte[] fileBytes) {
      return decryptFull(fileBytes, null);
   }

   /**
    * 解密文件。
    *
    * @param fileBytes 整个文件字节
    * @param metaOut   非 null 时，若文件是「带坐标绑定」的新格式，会把元数据写进去
    * @return 纯图片字节；失败返回 null
    */
   public static byte[] decryptFull(byte[] fileBytes, ImageBoundMeta[] metaOut) {
      try {
         if (fileBytes.length < MAGIC.length + 1 + 2 + 16 + 16) {
            return null;
         }

         int version = fileBytes[MAGIC.length] & 0xFF;
         if (version != VERSION_LEGACY && version != VERSION_BOUND) {
            return null;
         }

         int nameLen = (fileBytes[MAGIC.length + 1] & 255) << 8 | fileBytes[MAGIC.length + 2] & 255;
         int offset = MAGIC.length + 1 + 2;
         if (offset + nameLen + 16 > fileBytes.length) {
            return null;
         }

         offset += nameLen;
         byte[] iv = Arrays.copyOfRange(fileBytes, offset, offset + 16);
         offset += 16;
         byte[] encrypted = Arrays.copyOfRange(fileBytes, offset, fileBytes.length);
         Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
         cipher.init(2, deriveKey(), new IvParameterSpec(iv));
         byte[] plain = cipher.doFinal(encrypted);

         if (version == VERSION_BOUND) {
            // 密文 = [元数据长度(4)][元数据][图片字节]
            if (plain.length < 4) {
               return null;
            }

            int metaLen = (plain[0] & 0xFF) << 24 | (plain[1] & 0xFF) << 16 | (plain[2] & 0xFF) << 8 | (plain[3] & 0xFF);
            if (metaLen < 0 || 4 + metaLen > plain.length) {
               return null;
            }

            byte[] metaBytes = Arrays.copyOfRange(plain, 4, 4 + metaLen);
            byte[] image = Arrays.copyOfRange(plain, 4 + metaLen, plain.length);
            if (metaOut != null && metaOut.length > 0) {
               metaOut[0] = ImageBoundMeta.fromBytes(metaBytes);
            }

            return isImage(image) ? image : null;
         }

         return !isImage(plain) ? null : plain;
      } catch (Exception var7) {
         return null;
      }
   }

   /** 读取文件里记录的坐标绑定；非加密文件或没有绑定信息时返回 null。 */
   public static ImageBoundMeta readBoundMeta(byte[] fileBytes) {
      if (!isEncrypted(fileBytes)) {
         return null;
      }

      ImageBoundMeta[] holder = new ImageBoundMeta[1];
      byte[] image = decryptFull(fileBytes, holder);
      return image == null ? null : holder[0];
   }

   private static boolean isImage(byte[] data) {
      if (data != null && data.length >= 8) {
         for (int i = 0; i < PNG_MAGIC.length && data[i] == PNG_MAGIC[i]; i++) {
            if (i == PNG_MAGIC.length - 1) {
               return true;
            }
         }

         for (int ix = 0; ix < JPEG_MAGIC.length && data[ix] == JPEG_MAGIC[ix]; ix++) {
            if (ix == JPEG_MAGIC.length - 1) {
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   public static boolean isEncrypted(byte[] fileBytes) {
      if (fileBytes != null && fileBytes.length >= MAGIC.length) {
         for (int i = 0; i < MAGIC.length; i++) {
            if (fileBytes[i] != MAGIC[i]) {
               return false;
            }
         }

         return true;
      } else {
         return false;
      }
   }

   public static File resolveImageFile(File dir, String fileName) {
      if (dir != null && fileName != null) {
         String base = fileName;
         int dot = fileName.lastIndexOf(46);
         if (dot > 0) {
            String ext = fileName.substring(dot).toLowerCase();
            if (ext.equals(".png") || ext.equals(".jpg") || ext.equals(".jpeg")) {
               base = fileName.substring(0, dot);
            }
         }

         File startrail = new File(dir, base + ".startrail");
         if (startrail.exists()) {
            return startrail;
         }
         // 兼容旧版 MMmap 时期的 .mmap 加密文件
         File legacy = new File(dir, base + ".mmap");
         return legacy.exists() ? legacy : new File(dir, fileName);
      } else {
         return null;
      }
   }
}
