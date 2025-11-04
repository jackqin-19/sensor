package com.example.sensor;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import com.example.sensor.WifiHotspotUtils;

public class MainActivity extends AppCompatActivity implements SensorEventListener {

    private static final String TAG = "SensorApp";
    private static final int PERMISSION_REQUEST_CODE = 100;
    private static final int REQUEST_ENABLE_BLUETOOTH = 101;
    private static final int REQUEST_OPEN_WIFI_SETTINGS = 102;

    // 传感器相关
    private SensorManager sensorManager;
    private Sensor accelerometerSensor;
    private Sensor lightSensor;
    private TextView accelerometerData;
    private TextView lightData;

    // WiFi热点相关
    private Button startWifiHotspotButton;
    private TextView connectedDevicesWifi;
    private WifiManager wifiManager;
    private WifiHotspotUtils wifiHotspotUtils;
    private Handler wifiHandler;
    private Runnable wifiScanRunnable;

    // 蓝牙相关
    private BluetoothAdapter bluetoothAdapter;
    private Button startBluetoothButton;
    private TextView connectedDevicesBluetooth;
    private List<String> pairedDevicesList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 初始化UI组件
        initUI();

        // 请求必要的权限
        requestPermissions();

        // 初始化传感器
        initSensors();

        // 初始化WiFi管理器
        wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        wifiHotspotUtils = new WifiHotspotUtils(this);
        wifiHandler = new Handler(Looper.getMainLooper());

        // 初始化蓝牙
        initBluetooth();
    }

    private void initUI() {
        accelerometerData = findViewById(R.id.accelerometer_data);
        lightData = findViewById(R.id.light_data);
        startWifiHotspotButton = findViewById(R.id.start_wifi_hotspot_button);
        connectedDevicesWifi = findViewById(R.id.connected_devices_wifi);
        startBluetoothButton = findViewById(R.id.start_bluetooth_button);
        connectedDevicesBluetooth = findViewById(R.id.connected_devices_bluetooth);

        startWifiHotspotButton.setOnClickListener(v -> openWifiHotspotSettings());
        startBluetoothButton.setOnClickListener(v -> enableBluetooth());
    }

    private void requestPermissions() {
        List<String> permissions = new ArrayList<>();
        
        permissions.add(Manifest.permission.BLUETOOTH);
        permissions.add(Manifest.permission.BLUETOOTH_ADMIN);
        permissions.add(Manifest.permission.ACCESS_WIFI_STATE);
        permissions.add(Manifest.permission.CHANGE_WIFI_STATE);
        permissions.add(Manifest.permission.INTERNET);
        permissions.add(Manifest.permission.ACCESS_NETWORK_STATE);
        
        // 添加位置权限
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        
        // Android 10+ 需要额外权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permissions.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }

        ActivityCompat.requestPermissions(this, permissions.toArray(new String[0]), PERMISSION_REQUEST_CODE);
    }

    private void initSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        
        // 选择加速度传感器
        accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        
        // 选择光线传感器
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        if (accelerometerSensor == null) {
            Toast.makeText(this, "设备不支持加速度传感器", Toast.LENGTH_SHORT).show();
        }

        if (lightSensor == null) {
            Toast.makeText(this, "设备不支持光线传感器", Toast.LENGTH_SHORT).show();
        }
    }

    private void initBluetooth() {
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        pairedDevicesList = new ArrayList<>();

        if (bluetoothAdapter == null) {
            Toast.makeText(this, "设备不支持蓝牙", Toast.LENGTH_SHORT).show();
            startBluetoothButton.setEnabled(false);
        }

        // 注册蓝牙设备发现的广播接收器
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        registerReceiver(bluetoothReceiver, filter);
    }

    private void openWifiHotspotSettings() {
        // 检查相关权限
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CHANGE_WIFI_STATE) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "需要网络设置权限", Toast.LENGTH_SHORT).show();
            return;
        }

        boolean success = wifiHotspotUtils.openHotspotSettings();
        if (success) {
            Toast.makeText(this, "请在设置中开启WLAN热点", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "无法打开设置，请手动操作", Toast.LENGTH_SHORT).show();
        }

        // 开始定期检查连接的设备
        startWifiDevicesMonitoring();
    }

    private void enableBluetooth() {
        if (!bluetoothAdapter.isEnabled()) {
            // 检查蓝牙相关权限
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                    Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
                    startActivityForResult(enableBtIntent, REQUEST_ENABLE_BLUETOOTH);
                } else {
                    Toast.makeText(this, "需要蓝牙连接权限", Toast.LENGTH_SHORT).show();
                }
            } else {
                Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
                startActivityForResult(enableBtIntent, REQUEST_ENABLE_BLUETOOTH);
            }
        } else {
            scanForBluetoothDevices();
        }
    }

    private void scanForBluetoothDevices() {
        pairedDevicesList.clear();
        connectedDevicesBluetooth.setText("正在扫描蓝牙设备...");

        // 检查蓝牙扫描权限（Android 12及以上）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "需要蓝牙扫描权限", Toast.LENGTH_SHORT).show();
                return;
            }
        } 
        // 检查位置权限（Android 12以下版本需要）
        else if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "需要位置权限进行蓝牙扫描", Toast.LENGTH_SHORT).show();
            return;
        }

        if (bluetoothAdapter.isDiscovering()) {
            bluetoothAdapter.cancelDiscovery();
        }

        bluetoothAdapter.startDiscovery();
    }

    private void startWifiDevicesMonitoring() {
        if (wifiScanRunnable != null) {
            wifiHandler.removeCallbacks(wifiScanRunnable);
        }

        wifiScanRunnable = new Runnable() {
            @Override
            public void run() {
                updateConnectedWifiDevices();
                wifiHandler.postDelayed(this, 5000); // 每5秒更新一次
            }
        };

        wifiHandler.postDelayed(wifiScanRunnable, 1000);
    }

    private void updateConnectedWifiDevices() {
        // 使用工具类检查热点状态
        if (!wifiHotspotUtils.isWifiHotspotEnabled()) {
            connectedDevicesWifi.setText("WiFi热点未开启\n请在设置中开启WLAN热点后再试");
            return;
        }
        
        List<String> connectedDevices = getConnectedDevices();
        StringBuilder sb = new StringBuilder();
        
        // 检查是否只有提示信息而没有实际设备
        boolean hasRealDevices = false;
        for (String device : connectedDevices) {
            if (!device.contains("未检测到") && !device.contains("无法") && !device.contains("获取") && !device.contains("热点")) {
                hasRealDevices = true;
                break;
            }
        }
        
        if (!hasRealDevices) {
            sb.append("暂无设备连接到WiFi热点\n");
            sb.append("请确保：\n");
            sb.append("1. 热点已正确开启\n");
            sb.append("2. 设备已连接到热点\n");
            sb.append("3. 应用有足够权限\n");
            
            // 添加已知限制说明
            sb.append("\n说明：\n");
            sb.append("• 从Android 9开始，普通应用很难获取热点的连接设备信息\n");
            sb.append("• 完整的热点客户端列表通常需要系统级权限");
        } else {
            sb.append("检测到的设备：\n");
            for (String device : connectedDevices) {
                // 只显示实际设备信息
                if (!device.contains("未检测到") && !device.contains("无法") && !device.contains("获取") && !device.contains("热点")) {
                    sb.append("• ").append(device).append("\n");
                }
            }
        }
        
        connectedDevicesWifi.setText(sb.toString());
    }

    /**
     * 获取连接到WiFi热点的设备列表
     * @return 设备信息列表
     */
    private List<String> getConnectedDevices() {
        List<String> connectedDevices = new ArrayList<>();
        
        try {
            // 使用工具类获取连接设备信息
            List<HashMap<String, String>> devicesInfo = wifiHotspotUtils.getConnectedApInfo();
            
            if (devicesInfo.isEmpty()) {
                connectedDevices.add("未检测到连接设备");
            } else {
                // 格式化设备信息
                for (HashMap<String, String> deviceInfo : devicesInfo) {
                    String ip = deviceInfo.get("name");
                    String mac = deviceInfo.get("address");
                    
                    // 获取设备厂商信息
                    String manufacturer = wifiHotspotUtils.getDeviceManufacturerByMac(mac);
                    String formattedInfo;
                    
                    if (manufacturer != null) {
                        formattedInfo = manufacturer + " - IP: " + ip + ", MAC: " + mac;
                    } else {
                        formattedInfo = "IP: " + ip + ", MAC: " + mac;
                    }
                    
                    connectedDevices.add(formattedInfo);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "获取连接设备失败", e);
            connectedDevices.add("获取设备信息失败: " + e.getMessage());
        }
        
        return connectedDevices;
    }

    // 蓝牙广播接收器
    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();

            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                
                // 检查权限并安全获取设备信息
                String deviceInfo;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android 12及以上需要BLUETOOTH_CONNECT权限
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                        String deviceName = (device.getName() != null) ? device.getName() : "未知设备";
                        String deviceHardwareAddress = device.getAddress();
                        deviceInfo = deviceName + " (" + deviceHardwareAddress + ")";
                    } else {
                        // 没有权限时只显示MAC地址
                        String deviceHardwareAddress = device.getAddress();
                        deviceInfo = "未知设备" + " (" + deviceHardwareAddress + ")";
                    }
                } else {
                    // Android 12以下直接获取信息
                    String deviceName = (device.getName() != null) ? device.getName() : "未知设备";
                    String deviceHardwareAddress = device.getAddress();
                    deviceInfo = deviceName + " (" + deviceHardwareAddress + ")";
                }
                
                if (!pairedDevicesList.contains(deviceInfo)) {
                    pairedDevicesList.add(deviceInfo);
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                StringBuilder sb = new StringBuilder();
                if (pairedDevicesList.isEmpty()) {
                    sb.append("未发现蓝牙设备");
                } else {
                    sb.append("发现的蓝牙设备：\n");
                    for (String device : pairedDevicesList) {
                        sb.append("- " + device + "\n");
                    }
                }
                connectedDevicesBluetooth.setText(sb.toString());
            }
        }
    };

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (!allGranted) {
                Toast.makeText(this, "需要必要的权限才能运行此应用", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK) {
                scanForBluetoothDevices();
            } else {
                Toast.makeText(this, "蓝牙未开启", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 注册传感器监听器
        if (accelerometerSensor != null) {
            sensorManager.registerListener(this, accelerometerSensor, SensorManager.SENSOR_DELAY_NORMAL);
        }
        if (lightSensor != null) {
            sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 取消注册传感器监听器
        sensorManager.unregisterListener(this);
        
        // 停止WiFi设备监控
        if (wifiScanRunnable != null) {
            wifiHandler.removeCallbacks(wifiScanRunnable);
        }
        
        // 取消蓝牙发现
        if (bluetoothAdapter != null) {
            try {
                // 检查权限后再取消发现
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                        if (bluetoothAdapter.isDiscovering()) {
                            bluetoothAdapter.cancelDiscovery();
                        }
                    }
                } else {
                    // Android 12以下直接取消发现
                    if (bluetoothAdapter.isDiscovering()) {
                        bluetoothAdapter.cancelDiscovery();
                    }
                }
            } catch (SecurityException e) {
                Log.e(TAG, "取消蓝牙发现时发生安全异常", e);
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // 注销广播接收器
        unregisterReceiver(bluetoothReceiver);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float x = event.values[0];
            float y = event.values[1];
            float z = event.values[2];
            accelerometerData.setText(String.format("加速度传感器数据：\nx: %.2f\ny: %.2f\nz: %.2f", x, y, z));
        } else if (event.sensor.getType() == Sensor.TYPE_LIGHT) {
            float lightLevel = event.values[0];
            lightData.setText(String.format("光线传感器数据：%.2f lux", lightLevel));
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // 当传感器精度改变时的回调
        Log.d(TAG, "传感器精度改变: " + sensor.getType() + ", 精度: " + accuracy);
    }
}