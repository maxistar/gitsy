package me.maxistar.gitsy;

import android.content.Context;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatTextView;

public final class FolderHeading extends AppCompatTextView {
    private FolderLabel label;

    public FolderHeading(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void show(FolderLabel value) {
        label = value;
        setText(value.full);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (label != null) {
            int width = MeasureSpec.getSize(widthSpec) - getCompoundPaddingLeft() - getCompoundPaddingRight();
            String title = label.fit(path -> MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
                    || getPaint().measureText(path) <= width);
            if (!title.contentEquals(getText())) setText(title);
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
