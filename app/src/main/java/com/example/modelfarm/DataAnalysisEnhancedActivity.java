package com.example.modelfarm;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

public class DataAnalysisEnhancedActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_data_analysis_enhanced);
        PageData.report(this);
    }

}
