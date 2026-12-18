package com.example.modelfarm;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

public class EnvironmentMonitoringActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_environment_monitoring);
        PageData.report(this);
    }

}
