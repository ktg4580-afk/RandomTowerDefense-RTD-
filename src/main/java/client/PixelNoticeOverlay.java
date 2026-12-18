package client;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import javax.imageio.ImageIO;

public final class PixelNoticeOverlay extends JPanel {
    public enum Tone { INFO, WARNING, DANGER }

    private final BufferedImage ribbonImg = load("images/banner_classic_curtain.png");
    private final BufferedImage frameBlueImg = load("images/panel_grey_bolts_blue.png");
    private final BufferedImage frameGreyImg = load("images/panel_grey_bolts.png");
    private final BufferedImage cardBrownImg = load("images/panel_brown_corners_b.png");

    private boolean modalMode; // true: 버튼 있는 팝업, false: 자동 소멸 토스트
    private Tone tone = Tone.INFO;
    private String titleText = "";
    private String bodyText = "";
    private Runnable onConfirm;

    private final JButton confirmBtn = new JButton("확인");
    private final Timer toastTimer;
    private float alpha = 0f;
    private Timer fadeTimer;

    public PixelNoticeOverlay() {
        setOpaque(false);
        setLayout(null);
        setVisible(false);

        confirmBtn.setFont(new Font("SansSerif", Font.BOLD, 14));
        confirmBtn.setFocusPainted(false);
        confirmBtn.addActionListener(e -> hideModal());
        add(confirmBtn);

        toastTimer = new Timer(1700, e -> startFadeOut());
        toastTimer.setRepeats(false);
    }

    public void showToast(Tone tone, String title, String message) {
        if (modalMode && isVisible()) return; // 종료/중단 모달 떠 있을 때 덮어쓰지 않음
        this.modalMode = false;
        this.tone = tone;
        this.titleText = title;
        this.bodyText = message;
        this.onConfirm = null;
        confirmBtn.setVisible(false);
        layoutBox();
        showWithFade();
        toastTimer.restart();
    }

    public void showModal(Tone tone, String title, String message, String buttonLabel, Runnable onConfirm) {
        toastTimer.stop();
        this.modalMode = true;
        this.tone = tone;
        this.titleText = title;
        this.bodyText = message;
        this.onConfirm = onConfirm;
        confirmBtn.setText(buttonLabel != null ? buttonLabel : "확인");
        confirmBtn.setVisible(true);
        layoutBox();
        showWithFade();
    }

    private void hideModal() {
        toastTimer.stop();
        Runnable callback = this.onConfirm;
        this.onConfirm = null;
        setVisible(false);
        modalMode = false;
        if (callback != null) callback.run();
    }

    private void showWithFade() {
        if (fadeTimer != null) fadeTimer.stop();
        alpha = 1f;
        setVisible(true);
        revalidate();
        repaint();
    }

    private void startFadeOut() {
        if (fadeTimer != null) fadeTimer.stop();
        fadeTimer = new Timer(30, e -> {
            alpha -= 0.12f;
            if (alpha <= 0f) {
                alpha = 0f;
                fadeTimer.stop();
                setVisible(false);
            }
            repaint();
        });
        fadeTimer.start();
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        super.setBounds(x, y, width, height);
        layoutBox();
    }

    private Rectangle boxBounds() {
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        if (!modalMode) {
            int bw = Math.min(360, w - 36);
            int bh = 84;
            return new Rectangle((w - bw) / 2, (int) (h * 0.22), bw, bh);
        }
        int bw = Math.min(380, w - 44);
        int bh = 210;
        return new Rectangle((w - bw) / 2, (h - bh) / 2, bw, bh);
    }

    private void layoutBox() {
        Rectangle r = boxBounds();
        int btnW = 136;
        int btnH = 38;
        confirmBtn.setBounds(r.x + (r.width - btnW) / 2, r.y + r.height - btnH - 22, btnW, btnH);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (!isVisible() || alpha <= 0.01f) return;

        Graphics2D g2 = (Graphics2D) g.create();
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        Rectangle r = boxBounds();
        if (modalMode) {
            g2.setColor(new Color(10, 18, 30, 165));
            g2.fillRect(0, 0, getWidth(), getHeight());
            BufferedImage bg = (tone == Tone.INFO) ? cardBrownImg : frameBlueImg;
            drawNineSlice(g2, bg, r.x, r.y, r.width, r.height, 18);
            if (ribbonImg != null) {
                int rw = Math.min(250, r.width - 40);
                int rh = 54;
                g2.drawImage(ribbonImg, r.x + (r.width - rw) / 2, r.y - 24, rw, rh, null);
            }
        } else {
            drawNineSlice(g2, frameGreyImg, r.x, r.y, r.width, r.height, 14);
        }

        Color titleColor = switch (tone) {
            case DANGER -> new Color(255, 115, 115);
            case WARNING -> new Color(255, 222, 115);
            case INFO -> new Color(255, 246, 214);
        };
        Color bodyColor = modalMode && tone == Tone.INFO ? new Color(56, 38, 22) : Color.WHITE;

        g2.setFont(new Font("SansSerif", Font.BOLD, modalMode ? 18 : 14));
        g2.setColor(titleColor);
        FontMetrics tfm = g2.getFontMetrics();
        int titleY = modalMode ? r.y + 48 : r.y + 28;
        g2.drawString(titleText, r.x + (r.width - tfm.stringWidth(titleText)) / 2, titleY);

        g2.setFont(new Font("SansSerif", Font.PLAIN, modalMode ? 14 : 13));
        g2.setColor(bodyColor);
        String[] lines = bodyText.split("\n");
        int lineY = modalMode ? r.y + 84 : r.y + 52;
        for (String line : lines) {
            FontMetrics bfm = g2.getFontMetrics();
            g2.drawString(line, r.x + (r.width - bfm.stringWidth(line)) / 2, lineY);
            lineY += bfm.getHeight() + 3;
        }

        g2.dispose();
    }

    private static void drawNineSlice(Graphics2D g2, BufferedImage img, int x, int y, int w, int h, int slice) {
        if (img == null) {
            g2.setColor(new Color(42, 52, 66, 235));
            g2.fillRoundRect(x, y, w, h, 12, 12);
            return;
        }
        int iw = img.getWidth();
        int ih = img.getHeight();
        int s = Math.min(slice, Math.min(iw / 3, ih / 3));

        Object old = g2.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

        // 4 corners
        g2.drawImage(img, x, y, x + s, y + s, 0, 0, s, s, null);
        g2.drawImage(img, x + w - s, y, x + w, y + s, iw - s, 0, iw, s, null);
        g2.drawImage(img, x, y + h - s, x + s, y + h, 0, ih - s, s, ih, null);
        g2.drawImage(img, x + w - s, y + h - s, x + w, y + h, iw - s, ih - s, iw, ih, null);
        // edges & center
        g2.drawImage(img, x + s, y, x + w - s, y + s, s, 0, iw - s, s, null);
        g2.drawImage(img, x + s, y + h - s, x + w - s, y + h, s, ih - s, iw - s, ih, null);
        g2.drawImage(img, x, y + s, x + s, y + h - s, 0, s, s, ih - s, null);
        g2.drawImage(img, x + w - s, y + s, x + w, y + h - s, iw - s, s, iw, ih - s, null);
        g2.drawImage(img, x + s, y + s, x + w - s, y + h - s, s, s, iw - s, ih - s, null);

        if (old != null) g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, old);
    }

    private static BufferedImage load(String path) {
        try {
            URL url = PixelNoticeOverlay.class.getResource("/" + path);
            if (url != null) return ImageIO.read(url);
            File f = new File(path);
            if (f.isFile()) return ImageIO.read(f);
        } catch (IOException ignored) {
        }
        return null;
    }
}