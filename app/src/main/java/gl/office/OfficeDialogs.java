package gl.office;

import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

/** One explicit app style for confirmations, edit forms and legacy choice lists. */
final class OfficeDialogs extends AlertDialog.Builder {
    private final OfficeActivity activity;
    OfficeDialogs(Context context) { super(context); activity=(OfficeActivity)context; }
    @Override public AlertDialog create() {
        AlertDialog dialog=super.create();
        dialog.setOnShowListener(ignored -> {
            if(dialog.getWindow()!=null) {
                dialog.getWindow().setBackgroundDrawable(activity.frame(OfficeActivity.PANEL,0,22));
                dialog.getWindow().setLayout(Math.min(activity.dp(560),activity.getResources().getDisplayMetrics().widthPixels-activity.dp(24)),-2);
                dialog.getWindow().getDecorView().setPadding(activity.dp(10),activity.dp(8),activity.dp(10),activity.dp(8));
                color(dialog.getWindow().getDecorView());
            }
            ListView list=dialog.getListView();
            if(list!=null && list.getAdapter()!=null) {
                final ListAdapter original=list.getAdapter();
                list.setDivider(new android.graphics.drawable.ColorDrawable(OfficeActivity.PANEL)); list.setDividerHeight(activity.dp(5));
                list.setAdapter(new BaseAdapter() {
                    public int getCount() { return original.getCount(); }
                    public Object getItem(int p) { return original.getItem(p); }
                    public long getItemId(int p) { return original.getItemId(p); }
                    public View getView(int p,View recycled,ViewGroup parent) {
                        View v=original.getView(p,recycled,parent); color(v);
                        v.setBackground(activity.flat()); v.setMinimumHeight(activity.dp(50)); return v;
                    }
                });
            }
        });
        return dialog;
    }
    @Override public AlertDialog show() { AlertDialog d=create(); d.show(); return d; }
    private void color(View view) {
        if(view instanceof TextView) {
            TextView text=(TextView)view;
            text.setTextColor(view instanceof Button?OfficeActivity.BLUE:OfficeActivity.TEXT);
            if(view instanceof Button) { text.setAllCaps(false); view.setBackground(activity.flat()); }
        }
        if(view instanceof ViewGroup) for(int i=0;i<((ViewGroup)view).getChildCount();i++) color(((ViewGroup)view).getChildAt(i));
    }
}
