package cl.itatagroup.control;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** Deja a su hijo cuadrado y centrado en el espacio que haya: así la cruceta es redonda en cualquier teléfono. */
public final class Cuadrado extends FrameLayout {
    public Cuadrado(Context c, AttributeSet a) {
        super(c, a);
    }

    @Override protected void onMeasure(int ancho, int alto) {
        int w = MeasureSpec.getSize(ancho), h = MeasureSpec.getSize(alto);
        int lado = MeasureSpec.makeMeasureSpec(Math.min(w, h), MeasureSpec.EXACTLY);
        getChildAt(0).measure(lado, lado);
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean cambio, int l, int t, int r, int b) {
        int lado = getChildAt(0).getMeasuredWidth();
        int x = (r - l - lado) / 2, y = (b - t - lado) / 2;
        getChildAt(0).layout(x, y, x + lado, y + lado);
    }
}
