package android.app;

import android.content.Context;
import android.content.Intent;
import android.util.AttributeSet;
import android.view.ViewGroup;

/**
 * Заглушка скрытого класса framework (Android 9) — только для компиляции.
 * В APK не попадает (compileOnly); во время работы используется настоящий класс системы.
 */
public class ActivityView extends ViewGroup {

    public ActivityView(Context context) {
        super(context);
        throw new RuntimeException("stub");
    }

    public ActivityView(Context context, AttributeSet attrs) {
        super(context, attrs);
        throw new RuntimeException("stub");
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        throw new RuntimeException("stub");
    }

    public void setCallback(StateCallback callback) {
        throw new RuntimeException("stub");
    }

    public void startActivity(Intent intent) {
        throw new RuntimeException("stub");
    }

    public void release() {
        throw new RuntimeException("stub");
    }

    public int getVirtualDisplayId() {
        throw new RuntimeException("stub");
    }

    public abstract static class StateCallback {
        public abstract void onActivityViewReady(ActivityView view);

        public abstract void onActivityViewDestroyed(ActivityView view);
    }
}
