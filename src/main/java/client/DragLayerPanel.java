package client;

import javax.swing.*;
import java.awt.*;

public class DragLayerPanel extends JPanel {
    private Image dragImage;
    private Point cursorPoint;
    private Rectangle lastDirtyRect;
    private int iconWidth = 55;
    private int iconHeight = 55;

    public DragLayerPanel() {
        setOpaque(false);
        setLayout(null);
    }

    private Rectangle iconBounds(Point pt) {
        if (pt == null) return null;
        int pad = 4;
        return new Rectangle(
                pt.x - iconWidth / 2 - pad,
                pt.y - iconHeight / 2 - pad,
                iconWidth + pad * 2,
                iconHeight + pad * 2
        );
    }

    private void repaintDirty(Rectangle nextRect) {
        Rectangle union = null;
        if (lastDirtyRect != null) union = new Rectangle(lastDirtyRect);
        if (nextRect != null) {
            union = (union == null) ? new Rectangle(nextRect) : union.union(nextRect);
        }
        lastDirtyRect = nextRect;
        if (union != null) {
            repaint(union.x, union.y, union.width, union.height);
        } else {
            repaint();
        }
    }

    public void startDrag(ImageIcon icon, Point pointInDragLayer) {
        if (icon == null || icon.getImage() == null) {
            stopDrag();
            return;
        }
        this.dragImage = icon.getImage();
        this.iconWidth = icon.getIconWidth() > 0 ? icon.getIconWidth() : 55;
        this.iconHeight = icon.getIconHeight() > 0 ? icon.getIconHeight() : 55;
        this.cursorPoint = pointInDragLayer;
        repaintDirty(iconBounds(pointInDragLayer));
    }

    public void updateDragPosition(Point pointInDragLayer) {
        if (dragImage == null || pointInDragLayer == null) return;
        this.cursorPoint = pointInDragLayer;
        repaintDirty(iconBounds(pointInDragLayer));
    }

    public void stopDrag() {
        this.dragImage = null;
        this.cursorPoint = null;
        repaintDirty(null);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (dragImage == null || cursorPoint == null) return;

        Graphics2D g2d = (Graphics2D) g.create();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.65f));

        int drawX = cursorPoint.x - iconWidth / 2;
        int drawY = cursorPoint.y - iconHeight / 2;
        g2d.drawImage(dragImage, drawX, drawY, iconWidth, iconHeight, this);

        g2d.dispose();
    }
}