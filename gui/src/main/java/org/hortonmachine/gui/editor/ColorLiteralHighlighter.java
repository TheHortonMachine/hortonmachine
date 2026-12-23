/*
 * This file is part of HortonMachine (http://www.hortonmachine.org)
 * (C) Andrea Antonello - https://g-ant.eu
 *
 * The HortonMachine is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.hortonmachine.gui.editor;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JColorChooser;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.colorchooser.AbstractColorChooserPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;
import javax.swing.text.LayeredHighlighter;
import javax.swing.text.Position;
import javax.swing.text.View;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;

/**
 * Marks the color literals of a code editor with a swatch painted under their text, and lets the user
 * change them with a color chooser (ctrl+click on the literal).
 *
 * <p>Recognized literals:</p>
 * <ul>
 * <li>hex colors inside strings: <code>"#rrggbb"</code> and <code>"#rrggbbaa"</code>;</li>
 * <li>css colors inside strings: <code>"rgb(r, g, b)"</code> and <code>"rgba(r, g, b, a)"</code>, with a in [0, 1];</li>
 * <li><code>new Color(r, g, b)</code> and <code>new Color(r, g, b, a)</code> with integer components, outside comments.</li>
 * </ul>
 * <p>The three digits hex shortcut (<code>#rgb</code>) is not recognized, since the HortonMachine color utilities
 * read it differently than css does.</p>
 *
 * @author Andrea Antonello (https://g-ant.eu)
 */
public class ColorLiteralHighlighter {

    private static final Pattern HEX = Pattern.compile("#([0-9a-fA-F]{8}|[0-9a-fA-F]{6})(?![0-9a-zA-Z_])");
    private static final Pattern CSS_RGB = Pattern.compile(
            "\\brgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*(?:,\\s*(\\d*\\.?\\d+)\\s*)?\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NEW_COLOR = Pattern.compile(
            "\\bnew\\s+(?:java\\.awt\\.)?Color\\s*\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*(?:,\\s*(\\d{1,3})\\s*)?\\)");

    private static final int RESCAN_DELAY = 300;

    private enum Kind {
        HEX, CSS_RGB, NEW_COLOR
    }

    /**
     * A color literal found in the editor.
     *
     * @param kind the notation.
     * @param tag the highlight tag, which also tracks the literal's offsets while the text changes.
     * @param text the literal's text when it was found.
     * @param color the color it defines.
     * @param hasAlpha whether the literal states the alpha.
     */
    private record Literal( Kind kind, Highlighter.Highlight tag, String text, Color color, boolean hasAlpha ) {
    }

    private final RSyntaxTextArea editor;
    private final List<Literal> literals = new ArrayList<>();
    private final Timer rescanTimer = new Timer(RESCAN_DELAY, e -> rescan());
    private boolean handCursorShown = false;

    private final DocumentListener documentListener = new DocumentListener(){
        public void insertUpdate( DocumentEvent e ) {
            rescanTimer.restart();
        }
        public void removeUpdate( DocumentEvent e ) {
            rescanTimer.restart();
        }
        public void changedUpdate( DocumentEvent e ) {
        }
    };

    private final PropertyChangeListener documentSwapListener = e -> {
        if (e.getOldValue() instanceof Document oldDocument) {
            oldDocument.removeDocumentListener(documentListener);
        }
        if (e.getNewValue() instanceof Document newDocument) {
            newDocument.addDocumentListener(documentListener);
        }
        rescanTimer.restart();
    };

    private final MouseAdapter mouseHandler = new MouseAdapter(){
        @Override
        public void mousePressed( MouseEvent e ) {
            if (!SwingUtilities.isLeftMouseButton(e) || !isShortcutDown(e)) {
                return;
            }
            Literal literal = literalAt(e.getPoint());
            if (literal != null) {
                e.consume();
                Point screenPoint = e.getLocationOnScreen();
                SwingUtilities.invokeLater(() -> edit(literal, screenPoint));
            }
        }

        @Override
        public void mouseMoved( MouseEvent e ) {
            boolean overLiteral = isShortcutDown(e) && literalAt(e.getPoint()) != null;
            if (overLiteral != handCursorShown) {
                handCursorShown = overLiteral;
                editor.setCursor(Cursor.getPredefinedCursor(overLiteral ? Cursor.HAND_CURSOR : Cursor.TEXT_CURSOR));
            }
        }
    };

    private ColorLiteralHighlighter( RSyntaxTextArea editor ) {
        this.editor = editor;
        rescanTimer.setRepeats(false);
    }

    /**
     * Install the color swatches on an editor.
     *
     * @param editor the editor.
     * @return the highlighter, to {@link #uninstall()} it.
     */
    public static ColorLiteralHighlighter install( RSyntaxTextArea editor ) {
        ColorLiteralHighlighter highlighter = new ColorLiteralHighlighter(editor);
        editor.getDocument().addDocumentListener(highlighter.documentListener);
        editor.addPropertyChangeListener("document", highlighter.documentSwapListener);
        editor.addMouseListener(highlighter.mouseHandler);
        editor.addMouseMotionListener(highlighter.mouseHandler);
        highlighter.rescanTimer.start();
        return highlighter;
    }

    /**
     * Remove the swatches and all the listeners from the editor.
     */
    public void uninstall() {
        rescanTimer.stop();
        editor.getDocument().removeDocumentListener(documentListener);
        editor.removePropertyChangeListener("document", documentSwapListener);
        editor.removeMouseListener(mouseHandler);
        editor.removeMouseMotionListener(mouseHandler);
        clearHighlights();
    }

    private void clearHighlights() {
        Highlighter highlighter = editor.getHighlighter();
        for( Literal literal : literals ) {
            highlighter.removeHighlight(literal.tag());
        }
        literals.clear();
    }

    private void rescan() {
        clearHighlights();
        Document document = editor.getDocument();
        String text;
        try {
            text = document.getText(0, document.getLength());
        } catch (BadLocationException e) {
            return;
        }
        scan(text, HEX, Kind.HEX, true);
        scan(text, CSS_RGB, Kind.CSS_RGB, true);
        scan(text, NEW_COLOR, Kind.NEW_COLOR, false);
    }

    private void scan( String text, Pattern pattern, Kind kind, boolean insideString ) {
        Highlighter highlighter = editor.getHighlighter();
        Matcher matcher = pattern.matcher(text);
        while( matcher.find() ) {
            Token token = editor.modelToToken(matcher.start());
            if (token == null) {
                continue;
            }
            boolean isString = isString(token);
            if (insideString ? !isString : (isString || token.isComment())) {
                continue;
            }
            Color color = toColor(kind, matcher);
            if (color == null) {
                continue;
            }
            boolean hasAlpha = kind == Kind.HEX ? matcher.group(1).length() == 8 : matcher.group(4) != null;
            try {
                Object tag = highlighter.addHighlight(matcher.start(), matcher.end(), new SwatchPainter(color));
                literals.add(new Literal(kind, (Highlighter.Highlight) tag, matcher.group(), color, hasAlpha));
            } catch (BadLocationException e) {
                // the text changed meanwhile, the next scan will get it
            }
        }
    }

    private static boolean isString( Token token ) {
        int type = token.getType();
        return type == Token.LITERAL_STRING_DOUBLE_QUOTE || type == Token.LITERAL_CHAR || type == Token.LITERAL_BACKQUOTE;
    }

    private static Color toColor( Kind kind, Matcher matcher ) {
        if (kind == Kind.HEX) {
            String hex = matcher.group(1);
            int r = Integer.parseInt(hex.substring(0, 2), 16);
            int g = Integer.parseInt(hex.substring(2, 4), 16);
            int b = Integer.parseInt(hex.substring(4, 6), 16);
            int a = hex.length() == 8 ? Integer.parseInt(hex.substring(6, 8), 16) : 255;
            return new Color(r, g, b, a);
        }
        int r = Integer.parseInt(matcher.group(1));
        int g = Integer.parseInt(matcher.group(2));
        int b = Integer.parseInt(matcher.group(3));
        int a = 255;
        String alpha = matcher.group(4);
        if (alpha != null) {
            if (kind == Kind.CSS_RGB) {
                double fraction = Double.parseDouble(alpha);
                if (fraction > 1) {
                    return null;
                }
                a = (int) Math.round(fraction * 255);
            } else {
                a = Integer.parseInt(alpha);
            }
        }
        if (r > 255 || g > 255 || b > 255 || a > 255) {
            return null;
        }
        return new Color(r, g, b, a);
    }

    private static String format( Literal literal, Color c ) {
        boolean alpha = literal.hasAlpha() || c.getAlpha() < 255;
        switch( literal.kind() ) {
        case HEX:
            String hex = alpha
                    ? String.format("#%02x%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue(), c.getAlpha())
                    : String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
            boolean upperCase = !literal.text().equals(literal.text().toLowerCase(Locale.ROOT));
            return upperCase ? hex.toUpperCase(Locale.ROOT) : hex;
        case CSS_RGB:
            if (alpha) {
                String a = BigDecimal.valueOf(c.getAlpha() / 255.0).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
                        .toPlainString();
                return "rgba(" + c.getRed() + ", " + c.getGreen() + ", " + c.getBlue() + ", " + a + ")";
            }
            return "rgb(" + c.getRed() + ", " + c.getGreen() + ", " + c.getBlue() + ")";
        default:
            String prefix = literal.text().substring(0, literal.text().indexOf('(') + 1);
            return prefix + c.getRed() + ", " + c.getGreen() + ", " + c.getBlue() + (alpha ? ", " + c.getAlpha() : "") + ")";
        }
    }

    private static boolean isShortcutDown( MouseEvent e ) {
        return (e.getModifiersEx() & Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()) != 0;
    }

    private Literal literalAt( Point point ) {
        int offset = editor.viewToModel2D(point);
        if (offset < 0) {
            return null;
        }
        for( Literal literal : literals ) {
            if (offset >= literal.tag().getStartOffset() && offset <= literal.tag().getEndOffset()) {
                return literal;
            }
        }
        return null;
    }

    private void edit( Literal literal, Point screenPoint ) {
        if (!isUnchanged(literal)) {
            return;
        }
        Color picked = pickColor(literal.color(), screenPoint);
        if (picked == null || picked.equals(literal.color()) || !isUnchanged(literal)) {
            return;
        }
        int start = literal.tag().getStartOffset();
        int end = literal.tag().getEndOffset();
        editor.beginAtomicEdit();
        try {
            editor.replaceRange(format(literal, picked), start, end);
        } finally {
            editor.endAtomicEdit();
        }
    }

    /**
     * Show a modal color chooser with its top left corner at the given screen point, moved as needed
     * to stay inside the screen that contains the point.
     *
     * @return the chosen color or <code>null</code> if the dialog was canceled.
     */
    private Color pickColor( Color initialColor, Point screenPoint ) {
        JColorChooser chooser = new JColorChooser(initialColor);
        for( AbstractColorChooserPanel panel : chooser.getChooserPanels() ) {
            panel.setColorTransparencySelectionEnabled(true);
        }
        Color[] picked = new Color[1];
        JDialog dialog = JColorChooser.createDialog(editor, "Pick a color", true, chooser, e -> picked[0] = chooser.getColor(),
                null);
        dialog.pack();

        Rectangle screen = screenBoundsAt(screenPoint);
        int x = Math.max(screen.x, Math.min(screenPoint.x, screen.x + screen.width - dialog.getWidth()));
        int y = Math.max(screen.y, Math.min(screenPoint.y, screen.y + screen.height - dialog.getHeight()));
        dialog.setLocation(x, y);
        dialog.setVisible(true);
        dialog.dispose();
        return picked[0];
    }

    private Rectangle screenBoundsAt( Point screenPoint ) {
        for( GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices() ) {
            GraphicsConfiguration configuration = device.getDefaultConfiguration();
            if (configuration.getBounds().contains(screenPoint)) {
                return usableBounds(configuration);
            }
        }
        return usableBounds(editor.getGraphicsConfiguration());
    }

    /**
     * @return the screen bounds without taskbars and panels.
     */
    private static Rectangle usableBounds( GraphicsConfiguration configuration ) {
        Rectangle bounds = configuration.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
        return new Rectangle(bounds.x + insets.left, bounds.y + insets.top, bounds.width - insets.left - insets.right,
                bounds.height - insets.top - insets.bottom);
    }

    /**
     * @return <code>true</code> if the literal's text is still in the document where it was found.
     */
    private boolean isUnchanged( Literal literal ) {
        int start = literal.tag().getStartOffset();
        int end = literal.tag().getEndOffset();
        try {
            return editor.getDocument().getText(start, end - start).equals(literal.text());
        } catch (BadLocationException e) {
            return false;
        }
    }

    /**
     * Paints a bar in the color under the literal, with a thin outline so that it shows also on
     * backgrounds of similar color.
     */
    private static class SwatchPainter extends LayeredHighlighter.LayerPainter {
        private final Color color;

        SwatchPainter( Color color ) {
            this.color = color;
        }

        @Override
        public void paint( Graphics g, int p0, int p1, Shape bounds, JTextComponent c ) {
            // only painted as a layer, see paintLayer
        }

        @Override
        public Shape paintLayer( Graphics g, int offs0, int offs1, Shape bounds, JTextComponent c, View view ) {
            Rectangle r;
            if (offs0 == view.getStartOffset() && offs1 == view.getEndOffset()) {
                r = bounds.getBounds();
            } else {
                try {
                    r = view.modelToView(offs0, Position.Bias.Forward, offs1, Position.Bias.Backward, bounds).getBounds();
                } catch (BadLocationException e) {
                    return null;
                }
            }
            int height = Math.max(4, r.height / 5);
            int y = r.y + r.height - height;
            g.setColor(color);
            g.fillRect(r.x, y, r.width, height);
            Color fg = c.getForeground();
            g.setColor(new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 90));
            g.drawRect(r.x, y, r.width - 1, height - 1);
            return r;
        }
    }
}
