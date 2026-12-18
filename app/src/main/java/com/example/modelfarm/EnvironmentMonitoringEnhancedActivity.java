package com.example.modelfarm;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

public class EnvironmentMonitoringEnhancedActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_environment_monitoring_enhanced);
        PageData.report(this);
    }

    public static class Alert {
        private String title;
        private String message;
        private String time;
        private String level;

        public Alert(String title, String message, String time, String level) {
            this.title = title;
            this.message = message;
            this.time = time;
            this.level = level;
        }

        public String getTitle() { return title; }
        public String getMessage() { return message; }
        public String getTime() { return time; }
        public String getLevel() { return level; }
    }
}
