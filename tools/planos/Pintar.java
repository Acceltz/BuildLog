import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.stream.*;
import javax.imageio.ImageIO;

/**
 * Hace las imágenes de los planos que dejó PlanosRealesTest (lo que recibiría la pantalla del teléfono) y hojas de contacto de 12.
 * Uso: java tools/planos/Pintar.java build/tmp/planos-muestra [números…]
 */
public class Pintar {
    static BufferedImage paint(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 20))) {
            int w = in.readInt(), h = in.readInt();
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(new Color(0xF7F6F0)); g.fillRect(0, 0, w, h);
            int k;
            Line2D.Float l = new Line2D.Float();
            while ((k = in.readByte()) != 0) {
                if (k == 5) { // recorte: x0, y0, x1, y1 (todo el lienzo = sin recorte)
                    int n = in.readInt(); Path2D.Float p = new Path2D.Float();
                    for (int i = 0; i < n; i++) { float x = in.readFloat(), y = in.readFloat(); if (i == 0) p.moveTo(x, y); else p.lineTo(x, y); }
                    if (n > 0) p.closePath();
                    g.setClip(n == 0 ? null : p); continue;
                }
                if (k == 6) { // imagen: esquinas (arriba izq., arriba der., abajo der., abajo izq.) y puntos
                    float[] q = new float[8]; for (int i = 0; i < 8; i++) q[i] = in.readFloat();
                    int iw = in.readInt(), ih = in.readInt(); byte[] raw = new byte[4 * iw * ih]; in.readFully(raw); int[] px = new int[iw * ih];
                    java.nio.ByteBuffer.wrap(raw).asIntBuffer().get(px); BufferedImage im = new BufferedImage(iw, ih, BufferedImage.TYPE_INT_ARGB); im.setRGB(0, 0, iw, ih, px, 0, iw);
                    AffineTransform t = new AffineTransform(q[2] - q[0], q[3] - q[1], q[6] - q[0], q[7] - q[1], q[0], q[1]); t.scale(1.0 / iw, 1.0 / ih);
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g.drawImage(im, t, null);
                    continue;
                }
                int c = in.readInt() & 0xFFFFFF;
                if (k == 4) {
                    float x = in.readFloat(), y = in.readFloat(), px = in.readFloat(), rot = in.readFloat(), sx = in.readFloat(), span = in.readFloat(), line = in.readFloat(); int ha = in.readByte(), va = in.readByte();
                    byte[] b = new byte[in.readInt()]; in.readFully(b); String s = new String(b, StandardCharsets.UTF_8);
                    AffineTransform at = g.getTransform();
                    g.setColor(new Color(c)); g.setFont(new Font("SansSerif", Font.PLAIN, 12).deriveFont(px / 0.7f));
                    g.translate(x, y); g.rotate(-Math.toRadians(rot)); String[] ls = s.split("\n");
                    if (span > 0) { double m = 0; for (String q : ls) m = Math.max(m, g.getFontMetrics().getStringBounds(q, g).getWidth()); if (m > 0) sx = (float) Math.max(.3, Math.min(2.5, span / m)); }
                    g.scale(sx, 1); float lh = px * line, tot = (ls.length - 1) * lh;
                    float yy = va == 3 ? px : va == 2 ? px - (px + tot) / 2 : va == 1 ? -tot : 0;
                    for (int i = 0; i < ls.length; i++) { double n = g.getFontMetrics().getStringBounds(ls[i], g).getWidth(); g.drawString(ls[i], (float) (ha == 1 ? -n / 2 : ha == 2 ? -n : 0), yy + i * lh); }
                    g.setTransform(at); continue;
                }
                float lw = in.readFloat(); int n = in.readInt(); byte[] raw = new byte[4 * n]; in.readFully(raw);
                java.nio.FloatBuffer p = java.nio.ByteBuffer.wrap(raw).asFloatBuffer();
                if (k == 7) { Path2D.Float q = new Path2D.Float(); for (int i = 0; i + 1 < n; i += 2) if (i == 0) q.moveTo(p.get(0), p.get(1)); else q.lineTo(p.get(i), p.get(i + 1)); if (in.readByte() == 1) q.closePath(); g.setColor(new Color(c)); g.setStroke(new BasicStroke(lw, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER)); g.draw(q); }
                else if (k == 1) {
                    g.setColor(new Color(c)); g.setStroke(new BasicStroke(lw, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
                    for (int i = 0; i + 3 < n; i += 4) { l.setLine(p.get(i), p.get(i + 1), p.get(i + 2), p.get(i + 3)); g.draw(l); }
                } else if (k == 2) { g.setColor(new Color(c)); for (int i = 0; i + 1 < n; i += 2) g.fill(new Ellipse2D.Float(p.get(i) - 1.5f, p.get(i + 1) - 1.5f, 3, 3)); }
                else {
                    int rings = in.readInt(); int[] r = new int[rings + 1]; for (int i = 0; i <= rings; i++) r[i] = in.readInt();
                    Path2D.Float q = new Path2D.Float(Path2D.WIND_EVEN_ODD);
                    for (int i = 0; i < rings; i++) { if (r[i + 1] - r[i] < 3) continue; q.moveTo(p.get(2 * r[i]), p.get(2 * r[i] + 1)); for (int j = r[i] + 1; j < r[i + 1]; j++) q.lineTo(p.get(2 * j), p.get(2 * j + 1)); q.closePath(); }
                    g.setColor(new Color(c | (Math.round(lw * 255) << 24), true)); g.fill(q);
                }
            }
            g.dispose();
            return img;
        }
    }

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path d = Path.of(a[0]); Set<String> only = new HashSet<>(Arrays.asList(a).subList(1, a.length));
        List<File> fs; try (Stream<Path> s = Files.list(d)) { fs = s.map(Path::toFile).filter(f -> f.getName().endsWith(".bin") && (only.isEmpty() || only.contains(f.getName().replaceAll("[-.].*", "")))).sorted().collect(Collectors.toList()); }
        List<BufferedImage> small = fs.parallelStream().map(f -> {
            try {
                BufferedImage im = paint(f); ImageIO.write(im, "png", new File(f.getPath().replace(".bin", ".png")));
                double s = Math.min(396.0 / im.getWidth(), 390.0 / im.getHeight()); BufferedImage o = new BufferedImage(400, 410, BufferedImage.TYPE_INT_RGB); Graphics2D g = o.createGraphics();
                g.setColor(Color.GRAY); g.fillRect(0, 0, 400, 410); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(im.getScaledInstance((int) (im.getWidth() * s), (int) (im.getHeight() * s), Image.SCALE_AREA_AVERAGING), 2, 17, null);
                g.setColor(Color.WHITE); g.drawString(f.getName().replace(".bin", ""), 4, 13); g.dispose(); return o;
            } catch (Exception e) { System.out.println(f.getName() + " " + e); return new BufferedImage(400, 410, BufferedImage.TYPE_INT_RGB); }
        }).collect(Collectors.toList());
        for (int k = 0; k < small.size(); k += 12) {
            BufferedImage o = new BufferedImage(1600, 1230, BufferedImage.TYPE_INT_RGB); Graphics2D g = o.createGraphics();
            for (int i = k; i < Math.min(k + 12, small.size()); i++) g.drawImage(small.get(i), (i - k) % 4 * 400, (i - k) / 4 * 410, null);
            g.dispose(); ImageIO.write(o, "png", d.resolve(String.format(only.isEmpty() ? "hoja%02d.png" : "parte%02d.png", k / 12)).toFile());
        }
        System.out.println(fs.size() + " imágenes");
    }
}
