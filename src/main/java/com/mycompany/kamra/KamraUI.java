package com.mycompany.kamra;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.JComboBox;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;
import org.bytedeco.javacv.Java2DFrameConverter;
import org.bytedeco.javacv.OpenCVFrameGrabber;
import org.bytedeco.javacv.OpenCVFrameConverter;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.RectVector;
import org.bytedeco.opencv.opencv_objdetect.CascadeClassifier;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;

/**
 *
 * @author Kier Tan
 */
public class KamraUI extends javax.swing.JFrame {
    
    private static final java.util.logging.Logger logger = java.util.logging.Logger.getLogger(KamraUI.class.getName());
    
    private MediaDatabase mediaDb;
    private JCheckBox chkFavoritesOnly;
    private static final DateTimeFormatter DISPLAY_DATE_FMT = DateTimeFormatter.ofPattern("MMM dd, yyyy hh:mm a", Locale.US);

    private volatile boolean isRecording = false;
    private volatile boolean requestSnapshot = false;
    private volatile boolean toggleRecordingRequested = false;

    private static final File MEDIA_DIR = new File("kamra_media");
    private OpenCVFrameGrabber grabber;
    private FFmpegFrameRecorder recorder;
    private Thread cameraThread;
    private JPanel panelGallery;
    
    private volatile Filter activeFilter;
    private JComboBox<Filter> cmbFilters;

    public KamraUI() {
        initComponents();
        
        Filter[] filters = {
            new Camcorder90sFilter(),
            new ShadesFilter(),
            new DogFilter(),
            new NameKierFilter(),
            new GuessWhoFilter(),
            new NoFilter()
        };
        activeFilter = filters[0];
        cmbFilters = new JComboBox<>(filters);
        cmbFilters.addActionListener(e -> activeFilter = (Filter) cmbFilters.getSelectedItem());
        jPanel1.add(cmbFilters);

        if (!MEDIA_DIR.exists()) {
            MEDIA_DIR.mkdirs();
        }
        
        mediaDb = new MediaDatabase(new File(MEDIA_DIR, "kamra.db"));
        mediaDb.syncExistingFiles(MEDIA_DIR);

        JPanel galleryHeader = new JPanel(new BorderLayout());
        galleryHeader.setBackground(new Color(24, 24, 24));
        jLabel1.setForeground(Color.WHITE);
        galleryHeader.add(jLabel1, BorderLayout.CENTER);

        chkFavoritesOnly = new JCheckBox("★ Only");
        chkFavoritesOnly.setForeground(new Color(255, 204, 0));
        chkFavoritesOnly.setOpaque(false);
        chkFavoritesOnly.addActionListener(e -> refreshGallery());
        galleryHeader.add(chkFavoritesOnly, BorderLayout.EAST);

        jPanel2.add(galleryHeader, BorderLayout.NORTH);

        panelGallery = new JPanel();
        panelGallery.setLayout(new BoxLayout(panelGallery, BoxLayout.Y_AXIS));
        panelGallery.setBackground(new Color(24, 24, 24));
        jScrollPane1.setViewportView(panelGallery);
        jScrollPane1.setBorder(null);
        jScrollPane1.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        jScrollPane1.getVerticalScrollBar().setUnitIncrement(16);

        refreshGallery();

        startCameraStream();
    }
    
    private void startCameraStream() {
        cameraThread = new Thread(() -> {
            try {
                grabber = new OpenCVFrameGrabber(0);
                grabber.start();

                int actualWidth = grabber.getImageWidth();
                int actualHeight = grabber.getImageHeight();
                if (actualWidth <= 0 || actualHeight <= 0) {
                    actualWidth = 1280;
                    actualHeight = 720;
                }

                Java2DFrameConverter converter = new Java2DFrameConverter();

                SimpleDateFormat fileDateFormat = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);

                long recordStartTime = 0;
                File currentVideoFile = null;
                LocalDateTime recordStartDateTime = null;
                String recordStartFilterName = "No Filter";

                while (!Thread.currentThread().isInterrupted() && isDisplayable()) {
                    try {
                        Frame rawFrame = grabber.grab();
                        if (rawFrame == null) continue;

                        BufferedImage image = converter.convert(rawFrame);
                        if (image == null) continue;

                        if (toggleRecordingRequested) {
                            toggleRecordingRequested = false;
                            if (!isRecording) {
                                recordStartTime = System.currentTimeMillis();
                                recordStartDateTime = LocalDateTime.now();
                                Filter f = activeFilter;
                                recordStartFilterName = (f != null) ? f.getName() : "No Filter";
                                isRecording = true;
                            } else {
                                final File recordedFile = currentVideoFile;
                                MediaDatabase.MediaItem savedVideo = mediaDb.insertMedia(
                                        recordedFile.getName(),
                                        "VIDEO",
                                        recordStartDateTime != null ? recordStartDateTime : LocalDateTime.now(),
                                        recordStartFilterName
                                );
                                SwingUtilities.invokeLater(() -> {
                                    if (!chkFavoritesOnly.isSelected()) {
                                        addMediaItemToGallery(recordedFile, savedVideo);
                                    }
                                });
                            }
                        }

                        Filter currentFilter = activeFilter;
                        if (currentFilter != null) {
                            currentFilter.apply(new FilterContext(
                                    rawFrame, image, actualWidth, actualHeight, isRecording, recordStartTime
                            ));
                        }

                        if (requestSnapshot) {
                            requestSnapshot = false;
                            String photoName = "KAMRA_IMG_" + fileDateFormat.format(new Date()) + ".png";
                            File photoFile = new File(MEDIA_DIR, photoName);
                            ImageIO.write(image, "PNG", photoFile);

                            String filterName = (currentFilter != null) ? currentFilter.getName() : "No Filter";
                            MediaDatabase.MediaItem savedPhoto = mediaDb.insertMedia(
                                    photoName,
                                    "PHOTO",
                                    LocalDateTime.now(),
                                    filterName
                            );
                            SwingUtilities.invokeLater(() -> {
                                if (!chkFavoritesOnly.isSelected()) {
                                    addMediaItemToGallery(photoFile, savedPhoto);
                                }
                            });
                        }

                        if (isRecording && recorder != null) {
                            Frame processedFrame = converter.convert(image);
                            recorder.record(processedFrame);
                        }

                        int labelW = lblCamera.getWidth();
                        int labelH = lblCamera.getHeight();
                        if (labelW > 0 && labelH > 0) {
                            double scale = Math.min((double) labelW / actualWidth, (double) labelH / actualHeight);
                            int targetW = Math.max(1, (int) (actualWidth * scale));
                            int targetH = Math.max(1, (int) (actualHeight * scale));

                            Image scaledImg = image.getScaledInstance(targetW, targetH, Image.SCALE_FAST);
                            ImageIcon icon = new ImageIcon(scaledImg);

                            SwingUtilities.invokeLater(() -> lblCamera.setIcon(icon));
                        }
                    } catch (IOException frameEx) {
                    }
                }
            } catch (FrameGrabber.Exception e) {
            } finally {
                cleanup();
            }
        });
        cameraThread.setDaemon(true);
        cameraThread.start();
    }
    
private void refreshGallery() {
    panelGallery.removeAll();
    List<MediaDatabase.MediaItem> items = mediaDb.getMediaItems(
            chkFavoritesOnly != null && chkFavoritesOnly.isSelected()
    );
    // Insert in reverse if using index 0, or append in order (DESC from SQL)
    for (MediaDatabase.MediaItem meta : items) {
        File file = new File(MEDIA_DIR, meta.fileName());
        if (file.exists()) {
            panelGallery.add(createGalleryCard(file, meta));
        }
    }
    panelGallery.revalidate();
    panelGallery.repaint();
}

private void addMediaItemToGallery(File file, MediaDatabase.MediaItem meta) {
    panelGallery.add(createGalleryCard(file, meta), 0);
    panelGallery.revalidate();
    panelGallery.repaint();
}

private JPanel createGalleryCard(File file, MediaDatabase.MediaItem meta) {
    boolean isVideo = "VIDEO".equals(meta.mediaType());
    JPanel item = new JPanel(new BorderLayout(4, 2));
    item.setMaximumSize(new Dimension(200, 155));
    item.setPreferredSize(new Dimension(200, 155));
    item.setBackground(new Color(35, 35, 35));
    item.setBorder(BorderFactory.createLineBorder(new Color(60, 60, 60), 1));

    // Top bar: Capture datetime + Star Favorite toggle
    JPanel topBar = new JPanel(new BorderLayout());
    topBar.setOpaque(false);

    JLabel dateLbl = new JLabel(" " + meta.capturedAt().format(DISPLAY_DATE_FMT));
    dateLbl.setFont(new Font("SansSerif", Font.PLAIN, 10));
    dateLbl.setForeground(new Color(190, 190, 190));
    topBar.add(dateLbl, BorderLayout.CENTER);

    final boolean[] isFav = {meta.favorite()};
    JButton btnStar = new JButton(isFav[0] ? "★" : "☆");
    btnStar.setFocusPainted(false);
    btnStar.setBorderPainted(false);
    btnStar.setContentAreaFilled(false);
    btnStar.setCursor(new Cursor(Cursor.HAND_CURSOR));
    btnStar.setForeground(isFav[0] ? new Color(255, 204, 0) : Color.GRAY);
    btnStar.setToolTipText("Toggle Favorite");
    btnStar.addActionListener(e -> {
        isFav[0] = !isFav[0];
        mediaDb.setFavorite(meta.fileName(), isFav[0]);
        btnStar.setText(isFav[0] ? "★" : "☆");
        btnStar.setForeground(isFav[0] ? new Color(255, 204, 0) : Color.GRAY);
        if (chkFavoritesOnly.isSelected() && !isFav[0]) {
            refreshGallery();
        }
    });
    topBar.add(btnStar, BorderLayout.EAST);
    item.add(topBar, BorderLayout.NORTH);

    // Center: Thumbnail (clicking opens the file)
    BufferedImage thumb = null;
    if (isVideo) {
        try (FFmpegFrameGrabber fg = new FFmpegFrameGrabber(file)) {
            fg.start();
            Frame f = fg.grabImage();
            if (f != null) thumb = new Java2DFrameConverter().convert(f);
            fg.stop();
        } catch (Exception ignored) {}
    } else {
        try {
            thumb = ImageIO.read(file);
        } catch (IOException ignored) {}
    }

    JLabel thumbLbl = new JLabel();
    thumbLbl.setHorizontalAlignment(SwingConstants.CENTER);
    thumbLbl.setCursor(new Cursor(Cursor.HAND_CURSOR));
    if (thumb != null) {
        thumbLbl.setIcon(new ImageIcon(thumb.getScaledInstance(170, 88, Image.SCALE_SMOOTH)));
    } else {
        thumbLbl.setText(isVideo ? "[VIDEO]" : "[PHOTO]");
        thumbLbl.setForeground(Color.GRAY);
    }
    
    item.add(thumbLbl, BorderLayout.CENTER);

    // Bottom: Filename + Filter metadata
    JPanel footer = new JPanel(new GridLayout(2, 1));
    footer.setOpaque(false);

    JLabel nameLbl = new JLabel((isVideo ? "🎬 " : "📷 ") + meta.fileName(), SwingConstants.CENTER);
    nameLbl.setFont(new Font("Monospaced", Font.PLAIN, 10));
    nameLbl.setForeground(Color.LIGHT_GRAY);

    JLabel metaLbl = new JLabel(meta.metadataNote(), SwingConstants.CENTER);
    metaLbl.setFont(new Font("SansSerif", Font.ITALIC, 10));
    metaLbl.setForeground(new Color(140, 190, 255));

    footer.add(nameLbl);
    footer.add(metaLbl);
    item.add(footer, BorderLayout.SOUTH);
    
    MouseAdapter cardMouseAdapter = new MouseAdapter() {
        private boolean popupShown = false;

        @Override
        public void mouseClicked(MouseEvent e) {
            if (SwingUtilities.isLeftMouseButton(e) && !e.isPopupTrigger()) {
                try {
                    if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file);
                } catch (IOException ex) {
                    logger.log(java.util.logging.Level.WARNING, "Unable to open file", ex);
                }
            }
        }

        @Override
        public void mousePressed(MouseEvent e) {
            popupShown = false;
            handlePopup(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            handlePopup(e);
        }

        private void handlePopup(MouseEvent e) {
            if (!popupShown && (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e))) {
                popupShown = true;
                showGalleryContextMenu(e.getComponent(), e.getX(), e.getY(), file, meta);
            }
        }
    };

    item.addMouseListener(cardMouseAdapter);
    topBar.addMouseListener(cardMouseAdapter);
    dateLbl.addMouseListener(cardMouseAdapter);
    thumbLbl.addMouseListener(cardMouseAdapter);
    footer.addMouseListener(cardMouseAdapter);
    nameLbl.addMouseListener(cardMouseAdapter);
    metaLbl.addMouseListener(cardMouseAdapter);

    return item;
}
    
private void showGalleryContextMenu(java.awt.Component invoker, int x, int y, File file, MediaDatabase.MediaItem meta) {
    JPopupMenu popupMenu = new JPopupMenu();

    JMenuItem viewMetaItem = new JMenuItem("View Metadata");
    JMenuItem openDirItem = new JMenuItem("Open Media Directory");
    JMenuItem deleteItem = new JMenuItem("Delete File");

    viewMetaItem.addActionListener(e -> showMetadataDialog(file, meta));
    openDirItem.addActionListener(e -> openMediaDirectory(file));
    deleteItem.addActionListener(e -> confirmAndDelete(file));

    popupMenu.add(viewMetaItem);
    popupMenu.add(openDirItem);
    popupMenu.addSeparator();
    popupMenu.add(deleteItem);

    popupMenu.show(invoker, x, y);
}

private void showMetadataDialog(File file, MediaDatabase.MediaItem meta) {
    if (file == null || !file.exists()) {
        JOptionPane.showMessageDialog(this, "File no longer exists on disk.", "Error", JOptionPane.ERROR_MESSAGE);
        return;
    }

    try {
        BasicFileAttributes attrs = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        String sizeFormatted = String.format("%.2f KB", attrs.size() / 1024.0);

        String message = String.format(
                "<html><b>File Name:</b> %s<br>" +
                "<b>Media Type:</b> %s<br>" +
                "<b>Size:</b> %s<br>" +
                "<b>Captured At:</b> %s<br>" +
                "<b>Filter / Note:</b> %s<br>" +
                "<b>Favorites:</b> %s<br>" +
                "<b>Path:</b> %s</html>",
                file.getName(),
                meta.mediaType(),
                sizeFormatted,
                meta.capturedAt().format(DISPLAY_DATE_FMT),
                meta.metadataNote(),
                meta.favorite() ? "Yes ★" : "No",
                file.getAbsolutePath()
        );

        JOptionPane.showMessageDialog(this, message, "Media Metadata", JOptionPane.INFORMATION_MESSAGE);
    } catch (IOException ex) {
        JOptionPane.showMessageDialog(this, "Could not read file attributes: " + ex.getMessage(),
                "Metadata Error", JOptionPane.ERROR_MESSAGE);
    }
}

private void openMediaDirectory(File file) {
    if (file == null || !file.exists()) {
        JOptionPane.showMessageDialog(this, "File not found.", "Error", JOptionPane.ERROR_MESSAGE);
        return;
    }

    try {
        if (Desktop.isDesktopSupported()) {
            File parentDir = file.getParentFile();
            if (parentDir != null && parentDir.exists()) {
                Desktop.getDesktop().open(parentDir);
            }
        }
    } catch (IOException ex) {
        JOptionPane.showMessageDialog(this, "Failed to open directory: " + ex.getMessage(),
                "Error", JOptionPane.ERROR_MESSAGE);
    }
}

private void confirmAndDelete(File file) {
    int choice = JOptionPane.showConfirmDialog(
            this,
            "Permanently delete \"" + file.getName() + "\"?",
            "Confirm Delete",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
    );

    if (choice == JOptionPane.YES_OPTION) {
        try {
            if (Files.deleteIfExists(file.toPath())) {
                mediaDb.syncExistingFiles(MEDIA_DIR);
                refreshGallery();
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                    "Could not delete file: " + ex.getMessage(),
                    "Delete Failed",
                    JOptionPane.ERROR_MESSAGE);
        }
    }
}

private record FilterContext(
    Frame rawFrame,
    BufferedImage image,
    int width,
    int height,
    boolean isRecording,
    long recordStartTime
) {}

private static class FaceSmoother {
    private static final double ALPHA = 0.45; // Lower = smoother (0.3-0.5), Higher = snappier
    private static final int MAX_MISSED_FRAMES = 6;

    private boolean hasTrack = false;
    private double smoothX, smoothY, smoothW, smoothH;
    private int missedFrames = 0;

    public Rect update(RectVector detectedFaces) {
        if (detectedFaces != null && detectedFaces.size() > 0) {
            // Pick the largest detected face (ignores small background false positives)
            Rect best = detectedFaces.get(0);
            int bestArea = best.width() * best.height();
            for (long i = 1; i < detectedFaces.size(); i++) {
                Rect candidate = detectedFaces.get(i);
                int area = candidate.width() * candidate.height();
                if (area > bestArea) {
                    best = candidate;
                    bestArea = area;
                }
            }

            double rawX = best.x() * 2.0;
            double rawY = best.y() * 2.0;
            double rawW = best.width() * 2.0;
            double rawH = best.height() * 2.0;

            if (!hasTrack) {
                smoothX = rawX;
                smoothY = rawY;
                smoothW = rawW;
                smoothH = rawH;
                hasTrack = true;
            } else {
                // Snap immediately if user moved very far, otherwise smooth
                double jumpDist = Math.hypot(rawX - smoothX, rawY - smoothY);
                if (jumpDist > rawW * 0.8) {
                    smoothX = rawX;
                    smoothY = rawY;
                    smoothW = rawW;
                    smoothH = rawH;
                } else {
                    smoothX += ALPHA * (rawX - smoothX);
                    smoothY += ALPHA * (rawY - smoothY);
                    smoothW += ALPHA * (rawW - smoothW);
                    smoothH += ALPHA * (rawH - smoothH);
                }
            }
            missedFrames = 0;
        } else if (hasTrack) {
            missedFrames++;
            if (missedFrames > MAX_MISSED_FRAMES) {
                hasTrack = false;
                return null;
            }
        } else {
            return null;
        }

        return new Rect((int) Math.round(smoothX), (int) Math.round(smoothY),
                (int) Math.round(smoothW), (int) Math.round(smoothH));
    }
}

private static abstract class Filter {
    private final String name;

    protected Filter(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public abstract void apply(FilterContext ctx);

    @Override
    public String toString() {
        return name; // Displayed by JComboBox
    }
}

private static class NoFilter extends Filter {
    public NoFilter() {
        super("No Filter");
    }

    @Override
    public void apply(FilterContext ctx) {
        // No-op
    }
}

private static class Camcorder90sFilter extends Filter {
    private final Random rand = new Random();
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("MMM. dd yyyy", Locale.US);
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("hh:mm:ss a", Locale.US);

    public Camcorder90sFilter() {
        super("Camcorder 90s");
    }

    @Override
    public void apply(FilterContext ctx) {
        BufferedImage image = ctx.image();
        applyRetroFilter(image);

        Graphics2D g2d = image.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        Font osdFont = new Font("Courier New", Font.BOLD, (int) (ctx.width() * 0.035f));
        g2d.setFont(osdFont);

        int margin = (int) (ctx.width() * 0.05f);
        int bottom = ctx.height() - margin;

        Date now = new Date();
        drawShadowText(g2d, dateFormat.format(now).toUpperCase(Locale.US), margin, bottom - (int) (osdFont.getSize() * 1.2), Color.WHITE);
        drawShadowText(g2d, timeFormat.format(now).toUpperCase(Locale.US), margin, bottom, Color.WHITE);

        if (ctx.isRecording()) {
            long elapsed = System.currentTimeMillis() - ctx.recordStartTime();
            long totalSecs = elapsed / 1000;
            String durationText = String.format("%02d:%02d:%02d", totalSecs / 3600, (totalSecs % 3600) / 60, totalSecs % 60);
            int textWidth = g2d.getFontMetrics().stringWidth(durationText);
            drawShadowText(g2d, durationText, ctx.width() - margin - textWidth, bottom, new Color(220, 20, 20));

            if ((elapsed / 500) % 2 == 0) {
                String rec = "REC ●";
                drawShadowText(g2d, rec, ctx.width() - margin - g2d.getFontMetrics().stringWidth(rec), margin + osdFont.getSize(), new Color(220, 20, 20));
            }
        } else {
            String stby = "STBY";
            drawShadowText(g2d, stby, ctx.width() - margin - g2d.getFontMetrics().stringWidth(stby), margin + osdFont.getSize(), new Color(180, 180, 180));
        }
        g2d.dispose();
    }

    private void applyRetroFilter(BufferedImage image) {
        if (image == null || image.getRaster() == null) return;
        if (image.getRaster().getDataBuffer() instanceof DataBufferByte dataBufferByte) {
            byte[] pixels = dataBufferByte.getData();
            int channels = image.getColorModel().getNumComponents();
            if (channels >= 3) {
                for (int i = 0; i < pixels.length; i += channels) {
                    int b = pixels[i] & 0xFF;
                    int g = pixels[i + 1] & 0xFF;
                    int r = pixels[i + 2] & 0xFF;
                    int grain = rand.nextInt(25) - 12;

                    pixels[i]     = (byte) Math.min(255, Math.max(0, (int) (b * 0.90) + grain));
                    pixels[i + 1] = (byte) Math.min(255, Math.max(0, (int) (g * 1.05) + grain));
                    pixels[i + 2] = (byte) Math.min(255, Math.max(0, (int) (r * 0.95) + grain));
                }
            }
        }
    }

    private static void drawShadowText(Graphics2D g2d, String text, int x, int y, Color color) {
        g2d.setColor(Color.BLACK);
        g2d.drawString(text, x + 2, y + 2);
        g2d.setColor(color);
        g2d.drawString(text, x, y);
    }
}

private static class ShadesFilter extends Filter {
    private final FaceSmoother faceSmoother = new FaceSmoother();
    private final OpenCVFrameConverter.ToMat toMatConverter = new OpenCVFrameConverter.ToMat();
    private final RectVector detectedFaces = new RectVector();
    private final Mat grayMat = new Mat();
    private final Mat smallGray = new Mat();
    private CascadeClassifier faceDetector;
    private BufferedImage imgShades;

    public ShadesFilter() {
        super("Shades");
        loadArAssets();
    }

    private void loadArAssets() {
        try {
            File xmlFile = new File("assets/haarcascade_frontalface_default.xml");
            if (xmlFile.exists()) {
                faceDetector = new CascadeClassifier(xmlFile.getAbsolutePath());
            } else {
                System.err.println("Warning: haarcascade_frontalface_default.xml not found in assets/");
            }

            File shadesFile = new File("assets/sunglasses.png");
            if (shadesFile.exists()) {
                imgShades = ImageIO.read(shadesFile);
            }
        } catch (IOException e) {
            logger.log(java.util.logging.Level.WARNING, "Failed to load AR assets", e);
        }
    }

    @Override
    public void apply(FilterContext ctx) {
        if (faceDetector == null || faceDetector.empty()) return;

        Mat colorMat = toMatConverter.convert(ctx.rawFrame());
        if (colorMat == null || colorMat.empty()) return;

        cvtColor(colorMat, grayMat, COLOR_BGR2GRAY);
        org.bytedeco.opencv.global.opencv_imgproc.resize(
                grayMat,
                smallGray,
                new org.bytedeco.opencv.opencv_core.Size(grayMat.cols() / 2, grayMat.rows() / 2),
                0, 0, INTER_LINEAR
        );
        equalizeHist(smallGray, smallGray);

        faceDetector.detectMultiScale(smallGray, detectedFaces, 1.1, 5, 0,
                new org.bytedeco.opencv.opencv_core.Size(40, 40),
                new org.bytedeco.opencv.opencv_core.Size());

        Graphics2D g2d = ctx.image().createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        Rect face = faceSmoother.update(detectedFaces);
        if (face != null) {
            int fx = face.x();
            int fy = face.y();
            int fw = face.width();
            int fh = face.height();

            int shadesW = (int) (fw * 0.90);
            int shadesH = (int) (fh * 0.30);
            int shadesX = fx + (fw - shadesW) / 2;
            int shadesY = fy + (int) (fh * 0.24);

            if (imgShades != null) {
                g2d.drawImage(imgShades, shadesX, shadesY, shadesW, shadesH, null);
            } else {
                g2d.setColor(Color.BLACK);
                g2d.fillRect(shadesX, shadesY, shadesW, shadesH / 4);
                g2d.fillRect(shadesX + (int) (shadesW * 0.08), shadesY, (int) (shadesW * 0.36), shadesH);
                g2d.fillRect(shadesX + (int) (shadesW * 0.56), shadesY, (int) (shadesW * 0.36), shadesH);
            }
        }

        g2d.dispose();
    }
}

private static class DogFilter extends Filter {
    private final FaceSmoother faceSmoother = new FaceSmoother();
    private final OpenCVFrameConverter.ToMat toMatConverter = new OpenCVFrameConverter.ToMat();
    private final RectVector detectedFaces = new RectVector();
    //private final RectVector detectedMouths = new RectVector();
    private final Mat grayMat = new Mat();
    private final Mat smallGray = new Mat();
    
    private CascadeClassifier faceDetector;
    //private CascadeClassifier mouthDetector;
    private BufferedImage imgDog;
    //private BufferedImage imgTongue;

    public DogFilter() {
        super("Dog");
        loadArAssets();
    }

    private void loadArAssets() {
        try {
            File faceXml = new File("assets/haarcascade_frontalface_default.xml");
            if (faceXml.exists()) {
                faceDetector = new CascadeClassifier(faceXml.getAbsolutePath());
            } else {
                System.err.println("Warning: haarcascade_frontalface_default.xml not found in assets/");
            }
            /*
            File mouthXml = new File("assets/haarcascade_mcs_mouth.xml");
            if (mouthXml.exists()) {
                mouthDetector = new CascadeClassifier(mouthXml.getAbsolutePath());
            } else {
                System.err.println("Warning: haarcascade_mcs_mouth.xml not found in assets/");
            }
            */
            File dogFile = new File("assets/dog-filter.png");
            if (dogFile.exists()) {
                imgDog = ImageIO.read(dogFile);
            }
            /*
            File tongueFile = new File("assets/dog-tongue.png");
            if (tongueFile.exists()) {
                imgTongue = ImageIO.read(tongueFile);
            }
            */
        } catch (IOException e) {
            logger.log(java.util.logging.Level.WARNING, "Failed to load AR assets", e);
        }
    }

    @Override
    public void apply(FilterContext ctx) {
        if (faceDetector == null || faceDetector.empty()) return;

        Mat colorMat = toMatConverter.convert(ctx.rawFrame());
        if (colorMat == null || colorMat.empty()) return;

        cvtColor(colorMat, grayMat, COLOR_BGR2GRAY);
        org.bytedeco.opencv.global.opencv_imgproc.resize(
                grayMat,
                smallGray,
                new org.bytedeco.opencv.opencv_core.Size(grayMat.cols() / 2, grayMat.rows() / 2),
                0, 0, INTER_LINEAR
        );
        equalizeHist(smallGray, smallGray);

        faceDetector.detectMultiScale(smallGray, detectedFaces, 1.1, 5, 0,
                new org.bytedeco.opencv.opencv_core.Size(40, 40),
                new org.bytedeco.opencv.opencv_core.Size());

        Graphics2D g2d = ctx.image().createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        Rect face = faceSmoother.update(detectedFaces);
        if (face != null) {
            int fx = face.x();
            int fy = face.y();
            int fw = face.width();
            int fh = face.height();

            int dogW = (int) (fw * 1.35);
            int dogH = (int) (fh * 1.15);
            int dogX = fx + (fw - dogW) / 2;
            int dogY = fy - (int) (fh * 0.40);

            if (imgDog != null) {
                g2d.drawImage(imgDog, dogX, dogY, dogW, dogH, null);
            } else {
                g2d.setColor(Color.BLACK);
                g2d.fillRect(dogX, dogY, dogW, dogH / 4);
                g2d.fillRect(dogX + (int) (dogW * 0.08), dogY, (int) (dogW * 0.36), dogH);
                g2d.fillRect(dogX + (int) (dogW * 0.56), dogY, (int) (dogW * 0.36), dogH);
            }
        }

        g2d.dispose();
    }
}

private static class NameKierFilter extends Filter {
    private final FaceSmoother faceSmoother = new FaceSmoother();
    private final OpenCVFrameConverter.ToMat toMatConverter = new OpenCVFrameConverter.ToMat();
    private final RectVector detectedFaces = new RectVector();
    private final Mat grayMat = new Mat();
    private final Mat smallGray = new Mat();
    private CascadeClassifier faceDetector;
    private BufferedImage imgNameKier;

    public NameKierFilter() {
        super("Kier Tan");
        loadArAssets();
    }

    private void loadArAssets() {
        try {
            File xmlFile = new File("assets/haarcascade_frontalface_default.xml");
            if (xmlFile.exists()) {
                faceDetector = new CascadeClassifier(xmlFile.getAbsolutePath());
            } else {
                System.err.println("Warning: haarcascade_frontalface_default.xml not found in assets/");
            }

            File kierFile = new File("assets/nametag-kier-tan.png");
            if (kierFile.exists()) {
                imgNameKier = ImageIO.read(kierFile);
            }
        } catch (IOException e) {
            logger.log(java.util.logging.Level.WARNING, "Failed to load AR assets", e);
        }
    }

    @Override
    public void apply(FilterContext ctx) {
        if (faceDetector == null || faceDetector.empty()) return;

        Mat colorMat = toMatConverter.convert(ctx.rawFrame());
        if (colorMat == null || colorMat.empty()) return;

        cvtColor(colorMat, grayMat, COLOR_BGR2GRAY);
        org.bytedeco.opencv.global.opencv_imgproc.resize(
                grayMat,
                smallGray,
                new org.bytedeco.opencv.opencv_core.Size(grayMat.cols() / 2, grayMat.rows() / 2),
                0, 0, INTER_LINEAR
        );
        equalizeHist(smallGray, smallGray);

        faceDetector.detectMultiScale(smallGray, detectedFaces, 1.1, 5, 0,
                new org.bytedeco.opencv.opencv_core.Size(40, 40),
                new org.bytedeco.opencv.opencv_core.Size());

        Graphics2D g2d = ctx.image().createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        Rect face = faceSmoother.update(detectedFaces);
        if (face != null) {
            int fx = face.x();
            int fy = face.y();
            int fw = face.width();
            int fh = face.height();

            int nameKierW = (int) (fw * 0.90);
            int nameKierH = (int) (fh * 0.30);
            int nameKierX = fx + (fw - nameKierW) / 2;
            int nameKierY = fy - (int) (fh * 0.40);

            if (imgNameKier != null) {
                g2d.drawImage(imgNameKier, nameKierX, nameKierY, nameKierW, nameKierH, null);
            } else {
                g2d.setColor(Color.BLACK);
                g2d.fillRect(nameKierX, nameKierY, nameKierW, nameKierH / 4);
                g2d.fillRect(nameKierX + (int) (nameKierW * 0.08), nameKierY, (int) (nameKierW * 0.36), nameKierH);
                g2d.fillRect(nameKierX + (int) (nameKierW * 0.56), nameKierY, (int) (nameKierW * 0.36), nameKierH);
            }
        }

        g2d.dispose();
    }
}

private static class GuessWhoFilter extends Filter {
    private final FaceSmoother faceSmoother = new FaceSmoother();
    private final OpenCVFrameConverter.ToMat toMatConverter = new OpenCVFrameConverter.ToMat();
    private final RectVector detectedFaces = new RectVector();
    private final Mat grayMat = new Mat();
    private final Mat smallGray = new Mat();
    private CascadeClassifier faceDetector;
    private BufferedImage imgHands;

    public GuessWhoFilter() {
        super("Guess Who");
        loadArAssets();
    }

    private void loadArAssets() {
        try {
            File xmlFile = new File("assets/haarcascade_frontalface_default.xml");
            if (xmlFile.exists()) {
                faceDetector = new CascadeClassifier(xmlFile.getAbsolutePath());
            } else {
                System.err.println("Warning: haarcascade_frontalface_default.xml not found in assets/");
            }

            File shadesFile = new File("assets/hands.png");
            if (shadesFile.exists()) {
                imgHands = ImageIO.read(shadesFile);
            }
        } catch (IOException e) {
            logger.log(java.util.logging.Level.WARNING, "Failed to load AR assets", e);
        }
    }

    @Override
    public void apply(FilterContext ctx) {
        if (faceDetector == null || faceDetector.empty()) return;

        Mat colorMat = toMatConverter.convert(ctx.rawFrame());
        if (colorMat == null || colorMat.empty()) return;

        cvtColor(colorMat, grayMat, COLOR_BGR2GRAY);
        org.bytedeco.opencv.global.opencv_imgproc.resize(
                grayMat,
                smallGray,
                new org.bytedeco.opencv.opencv_core.Size(grayMat.cols() / 2, grayMat.rows() / 2),
                0, 0, INTER_LINEAR
        );
        equalizeHist(smallGray, smallGray);

        faceDetector.detectMultiScale(smallGray, detectedFaces, 1.1, 5, 0,
                new org.bytedeco.opencv.opencv_core.Size(40, 40),
                new org.bytedeco.opencv.opencv_core.Size());

        Graphics2D g2d = ctx.image().createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        Rect face = faceSmoother.update(detectedFaces);
        if (face != null) {
            int fx = face.x();
            int fy = face.y();
            int fw = face.width();
            int fh = face.height();

            int handsW = (int) (fw * 1.20);
            int handsH = (int) (fh * 1);
            int handsX = fx + (fw - handsW) / 2;
            int handsY = fy + (int) (fh * 0.01);

            if (imgHands != null) {
                g2d.drawImage(imgHands, handsX, handsY, handsW, handsH, null);
            } else {
                g2d.setColor(Color.BLACK);
                g2d.fillRect(handsX, handsY, handsW, handsH / 4);
                g2d.fillRect(handsX + (int) (handsW * 0.08), handsY, (int) (handsW * 0.36), handsH);
                g2d.fillRect(handsX + (int) (handsW * 0.56), handsY, (int) (handsW * 0.36), handsH);
            }
        }

        g2d.dispose();
    }
}

    private void cleanup() {
        try {
            if (recorder != null) { recorder.stop(); recorder.release(); }
            if (grabber != null) { grabber.stop(); grabber.release(); }
        } catch (FFmpegFrameRecorder.Exception | FrameGrabber.Exception ignored) {}
    }
    
    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        lblCamera = new javax.swing.JLabel();
        jPanel1 = new javax.swing.JPanel();
        btnPhoto = new javax.swing.JButton();
        btnRecord = new javax.swing.JButton();
        jPanel2 = new javax.swing.JPanel();
        jLabel1 = new javax.swing.JLabel();
        jScrollPane1 = new javax.swing.JScrollPane();

        setDefaultCloseOperation(javax.swing.WindowConstants.EXIT_ON_CLOSE);
        setTitle("KAMRA");

        lblCamera.setBackground(new java.awt.Color(20, 20, 20));
        lblCamera.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        lblCamera.setOpaque(true);
        lblCamera.setPreferredSize(new java.awt.Dimension(960, 540));
        getContentPane().add(lblCamera, java.awt.BorderLayout.CENTER);

        jPanel1.setBackground(new java.awt.Color(15, 15, 15));

        btnPhoto.setText("Take Photo");
        btnPhoto.addActionListener(this::btnPhotoActionPerformed);
        jPanel1.add(btnPhoto);

        btnRecord.setText("Start Recording");
        btnRecord.addActionListener(this::btnRecordActionPerformed);
        jPanel1.add(btnRecord);

        getContentPane().add(jPanel1, java.awt.BorderLayout.PAGE_END);

        jPanel2.setPreferredSize(new java.awt.Dimension(220, 0));
        jPanel2.setLayout(new java.awt.BorderLayout());

        jLabel1.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        jLabel1.setText("GALLERY");
        jLabel1.setAlignmentY(0.0F);
        jPanel2.add(jLabel1, java.awt.BorderLayout.NORTH);
        jPanel2.add(jScrollPane1, java.awt.BorderLayout.CENTER);

        getContentPane().add(jPanel2, java.awt.BorderLayout.LINE_END);

        pack();
    }// </editor-fold>//GEN-END:initComponents

    private void btnPhotoActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnPhotoActionPerformed
        // TODO add your handling code here:
        requestSnapshot = true;
    }//GEN-LAST:event_btnPhotoActionPerformed

    private void btnRecordActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnRecordActionPerformed
        // TODO add your handling code here:
        toggleRecordingRequested = true;
    }//GEN-LAST:event_btnRecordActionPerformed

    /**
     * @param args the command line arguments
     */
    public static void main(String args[]) {
        /* Set the Nimbus look and feel */
        //<editor-fold defaultstate="collapsed" desc=" Look and feel setting code (optional) ">
        /* If Nimbus (introduced in Java SE 6) is not available, stay with the default look and feel.
         * For details see http://download.oracle.com/javase/tutorial/uiswing/lookandfeel/plaf.html 
         */
        try {
            for (javax.swing.UIManager.LookAndFeelInfo info : javax.swing.UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    javax.swing.UIManager.setLookAndFeel(info.getClassName());
                    break;
                }
            }
        } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException ex) {
            logger.log(java.util.logging.Level.SEVERE, null, ex);
        }
        //</editor-fold>

        /* Create and display the form */
        java.awt.EventQueue.invokeLater(() -> new KamraUI().setVisible(true));
    }

    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JButton btnPhoto;
    private javax.swing.JButton btnRecord;
    private javax.swing.JLabel jLabel1;
    private javax.swing.JPanel jPanel1;
    private javax.swing.JPanel jPanel2;
    private javax.swing.JScrollPane jScrollPane1;
    private javax.swing.JLabel lblCamera;
    // End of variables declaration//GEN-END:variables
}
