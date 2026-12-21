package cn.bg7qvu.sdutplus;

import androidx.appcompat.app.AppCompatActivity;

public class CourseDetailActivity extends AppCompatActivity {
    @Override
    protected void attachBaseContext(android.content.Context context) {
        super.attachBaseContext(cn.bg7qvu.sdutplus.manager.AppThemeCoordinator.INSTANCE.wrapContext(context));
    }
}
