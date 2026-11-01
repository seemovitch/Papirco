import java.io.*;
import java.nio.file.*;
import java.util.*;

// Spaja PNG slike (16..256 px) u jedan .ico (PNG zapisi unutar ICO, podrzano od Windows Vista)
public class MakeIco {
    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]);
        List<byte[]> imgs = new ArrayList<>();
        List<int[]> sizes = new ArrayList<>();
        for (int i = 1; i < a.length; i++) {
            byte[] b = Files.readAllBytes(Path.of(a[i]));
            int w = ((b[16] & 0xff) << 24) | ((b[17] & 0xff) << 16) | ((b[18] & 0xff) << 8) | (b[19] & 0xff);
            int h = ((b[20] & 0xff) << 24) | ((b[21] & 0xff) << 16) | ((b[22] & 0xff) << 8) | (b[23] & 0xff);
            imgs.add(b);
            sizes.add(new int[]{w, h});
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(bo);
        le16(d, 0); le16(d, 1); le16(d, imgs.size());
        int offset = 6 + 16 * imgs.size();
        for (int i = 0; i < imgs.size(); i++) {
            int w = sizes.get(i)[0], h = sizes.get(i)[1];
            d.writeByte(w >= 256 ? 0 : w); d.writeByte(h >= 256 ? 0 : h);
            d.writeByte(0); d.writeByte(0);
            le16(d, 1); le16(d, 32);
            le32(d, imgs.get(i).length); le32(d, offset);
            offset += imgs.get(i).length;
        }
        for (byte[] b : imgs) d.write(b);
        Files.write(out, bo.toByteArray());
        System.out.println("ico " + imgs.size() + " slika, " + bo.size() + " B");
    }
    static void le16(DataOutputStream d, int v) throws IOException { d.writeByte(v & 0xff); d.writeByte((v >> 8) & 0xff); }
    static void le32(DataOutputStream d, int v) throws IOException { le16(d, v & 0xffff); le16(d, (v >>> 16) & 0xffff); }
}
