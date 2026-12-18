package com.example.modelfarm;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import android.content.DialogInterface;
import com.example.modelfarm.monitor.CameraActivity;
import com.example.modelfarm.network.RetrofitClient;
import com.example.modelfarm.network.models.ApiResponse;
import com.example.modelfarm.network.models.Device;
import com.example.modelfarm.network.models.UpdateDeviceRequest;
import com.example.modelfarm.network.services.DeviceApiService;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class LiveStreamActivity extends CameraActivity {
    private Device currentDevice;
    private String currentStreamUrl;

    @Override
    protected void editSecret(Device camera) {
        currentDevice = camera;
        currentStreamUrl = camera.getUrl();
        showUpdateSecretDialog();
    }

    private void showUpdateSecretDialog() {
        if (currentDevice == null || TextUtils.isEmpty(currentStreamUrl)) {
            Toast.makeText(this, "请先加载推流地址", Toast.LENGTH_SHORT).show();
            return;
        }

        // 从当前URL中提取密钥
        String currentSecret = extractSecretFromUrl(currentStreamUrl);
        
        LayoutInflater inflater = LayoutInflater.from(this);
        View dialogView = inflater.inflate(R.layout.dialog_update_secret, null);
        EditText etSecret = dialogView.findViewById(R.id.et_secret);
        if (!TextUtils.isEmpty(currentSecret)) {
            etSecret.setText(currentSecret);
        }

        new AlertDialog.Builder(this)
            .setTitle("更新流密钥")
            .setView(dialogView)
            .setPositiveButton("更新", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    String newSecret = etSecret.getText().toString().trim();
                    if (TextUtils.isEmpty(newSecret)) {
                        Toast.makeText(LiveStreamActivity.this, "请输入密钥", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    updateStreamSecret(newSecret);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /**
     * 从URL中提取密钥
     */
    private String extractSecretFromUrl(String url) {
        try {
            URI uri = new URI(url);
            String query = uri.getQuery();
            if (!TextUtils.isEmpty(query) && query.contains("secret=")) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("secret=")) {
                        return param.substring(7);
                    }
                }
            }
        } catch (URISyntaxException e) {
            android.util.Log.e("LiveStream", "解析URL失败: " + e.getMessage());
        }
        return "";
    }

    /**
     * 更新推流密钥
     * 注意：这里需要根据后端API的实际实现来更新
     * 可能需要更新设备的properties中的secret字段，或者通过其他方式
     */
    private void updateStreamSecret(String newSecret) {
        if (currentDevice == null) {
            Toast.makeText(this, "设备信息不可用", Toast.LENGTH_SHORT).show();
            return;
        }

        // 构建新的推流URL（使用新密钥）
        String newStreamUrl = buildStreamUrlWithSecret(currentStreamUrl, newSecret);
        
        // 更新设备的properties，将新密钥存储
        Map<String, Object> properties = currentDevice.getProperties() != null ? 
            new HashMap<>(currentDevice.getProperties()) : new HashMap<>();
        properties.put("secret", newSecret);
        
        // 构建更新请求
        UpdateDeviceRequest request = new UpdateDeviceRequest(
            currentDevice.getId(),
            currentDevice.getSiteId(),
            currentDevice.getName(),
            currentDevice.getPushName(),
            currentDevice.getType(),
            currentDevice.getStatus(),
            properties
        );

        RetrofitClient.create(this, DeviceApiService.class).updateDevice(request).enqueue(new Callback<ApiResponse>() {
            @Override
            public void onResponse(Call<ApiResponse> call, Response<ApiResponse> response) {
                runOnUiThread(() -> {
                    if (response.isSuccessful() && response.body() != null && response.body().getCode() == 200) {
                        Toast.makeText(LiveStreamActivity.this, "密钥更新成功，请重新加载推流", Toast.LENGTH_SHORT).show();
                        // 重新加载推流地址（后端会返回新的URL）
                        loadStreamUrl();
                    } else {
                        String errorMsg = response.body() != null ? response.body().getMessage() : "更新密钥失败";
                        Toast.makeText(LiveStreamActivity.this, errorMsg, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onFailure(Call<ApiResponse> call, Throwable t) {
                runOnUiThread(() -> {
                    Toast.makeText(LiveStreamActivity.this, "网络错误: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /**
     * 使用新密钥构建推流URL
     */
    private String buildStreamUrlWithSecret(String originalUrl, String newSecret) {
        try {
            URI uri = new URI(originalUrl);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            String path = uri.getPath();
            int port = uri.getPort();
            
            // 构建新URL，替换密钥参数
            StringBuilder newUrl = new StringBuilder();
            newUrl.append(scheme).append("://");
            if (host != null) {
                newUrl.append(host);
            }
            if (port != -1) {
                newUrl.append(":").append(port);
            }
            if (path != null) {
                newUrl.append(path);
            }
            newUrl.append("?secret=").append(newSecret);
            
            return newUrl.toString();
        } catch (URISyntaxException e) {
            android.util.Log.e("LiveStream", "构建URL失败: " + e.getMessage());
            return originalUrl;
        }
    }
}
