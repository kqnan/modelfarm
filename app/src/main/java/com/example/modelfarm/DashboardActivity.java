package com.example.modelfarm;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.modelfarm.R;
import com.example.modelfarm.network.RetrofitClient;
import com.example.modelfarm.network.services.EnterpriseApiService;
import com.example.modelfarm.network.models.ApiResponse;
import com.example.modelfarm.network.models.EnterpriseStats;

import company.company_info;
import personal.profile;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

import farm.farm_list;
import logins.login;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.card.MaterialCardView;

/**
 * 智慧养殖系统主控制台
 * 提供养殖场管理、环境监控、设备管理、数据分析等功能入口
 */
public class DashboardActivity extends AppCompatActivity {

    // 功能模块卡片
    private MaterialCardView cardDeviceManagement;
    private MaterialCardView cardFarmManagement;
    private MaterialCardView cardCompanyInfo;
    private MaterialCardView cardProfile;
    private MaterialCardView cardOrderManagement;

    // 实时数据显示
    private TextView tvTemperature;
    private TextView tvHumidity;
    private TextView tvWelcome;
    private TextView tvFarmCount;
    private TextView tvDeviceCount;
    private TextView tvAlertCount;

    // 数据更新处理器
    private Handler dataUpdateHandler = new Handler();
    private Runnable dataUpdateRunnable;
    
    // API相关
    private EnterpriseApiService enterpriseApi;
    
    // 动画和交互
    private Animation cardClickAnimation;
    private Animation fadeInAnimation;
    private SharedPreferences preferences;
    private static final String PREFS_NAME = "SmartFarmPrefs";
    private static final String KEY_FIRST_VISIT = "first_visit";
    

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_dashboard);

        initViews();
        initApiComponents();
        initAnimations();
        initPreferences();
        initBottomNavigation();
        setupClickListeners();
        PageData.dashboard(this);
        checkFirstVisit();
    }


    /**
     * 初始化API组件
     */
    private void initApiComponents() {
        enterpriseApi = RetrofitClient.create(this, EnterpriseApiService.class);
    }

    private void initViews() {
        // 功能模块卡片
        cardDeviceManagement = findViewById(R.id.card_device_management);
        cardFarmManagement = findViewById(R.id.card_farm_management);
        cardCompanyInfo = findViewById(R.id.card_company_info);
        cardProfile = findViewById(R.id.card_profile);
        cardOrderManagement = findViewById(R.id.card_order_management);

        // 实时数据显示
        tvTemperature = findViewById(R.id.tv_temperature);
        tvHumidity = findViewById(R.id.tv_humidity);
        tvWelcome = findViewById(R.id.tv_welcome);
        tvFarmCount = findViewById(R.id.tv_farm_count);
        tvDeviceCount = findViewById(R.id.tv_device_count);
        tvAlertCount = findViewById(R.id.tv_alert_count);
    }

    private void initAnimations() {
        // 初始化动画
        cardClickAnimation = AnimationUtils.loadAnimation(this, R.anim.card_click);
        fadeInAnimation = AnimationUtils.loadAnimation(this, R.anim.fade_in);
    }

    private void initPreferences() {
        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    private void initBottomNavigation() {
        BottomNavigationView bottomNavigationView = findViewById(R.id.bottomNavigation);
        if (bottomNavigationView == null) {
            return;
        }

        bottomNavigationView.setSelectedItemId(R.id.menu_dashboard);
        bottomNavigationView.setOnItemSelectedListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.menu_dashboard) {
                return true;
            } else if (itemId == R.id.menu_devices) {
                startActivity(new Intent(DashboardActivity.this, DeviceManagementActivity.class));
            } else if (itemId == R.id.menu_farms) {
                startActivity(new Intent(DashboardActivity.this, farm_list.class));
            } else if (itemId == R.id.menu_orders) {
                startActivity(new Intent(DashboardActivity.this, OrderListActivity.class));
            } else if (itemId == R.id.menu_company) {
                startActivity(new Intent(DashboardActivity.this, company_info.class));
            }
               else {
                return false;
            }
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            return true;
        });
    }

    private void checkFirstVisit() {
        boolean isFirstVisit = preferences.getBoolean(KEY_FIRST_VISIT, true);
        if (isFirstVisit) {
            showWelcomeGuide();
            preferences.edit().putBoolean(KEY_FIRST_VISIT, false).apply();
        }
    }

    private void showWelcomeGuide() {
        Toast.makeText(this, "欢迎使用智慧养殖系统！点击各功能模块开始使用", Toast.LENGTH_LONG).show();
    }

    private void setupClickListeners() {
        // 设备管理 - 智能设备监控
        cardDeviceManagement.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.startAnimation(cardClickAnimation);
                Intent intent = new Intent(DashboardActivity.this, DeviceManagementActivity.class);
                startActivity(intent);
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            }
        });

        // 农场管理 - 养殖场管理
        cardFarmManagement.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.startAnimation(cardClickAnimation);
                Intent intent = new Intent(DashboardActivity.this, farm_list.class);
                startActivity(intent);
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            }
        });

        // 企业信息 - 养殖企业信息
        cardCompanyInfo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.startAnimation(cardClickAnimation);
                Intent intent = new Intent(DashboardActivity.this, company.company_info.class);
                startActivity(intent);
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            }
        });

        // 个人资料 - 用户信息管理
        cardProfile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.startAnimation(cardClickAnimation);
                Intent intent = new Intent(DashboardActivity.this, personal.profile.class);
                startActivity(intent);
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            }
        });

        // 工单管理 - 列表页
        cardOrderManagement.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.startAnimation(cardClickAnimation);
                Intent intent = new Intent(DashboardActivity.this, OrderListActivity.class);
                startActivity(intent);
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
            }
        });

    }


 }
