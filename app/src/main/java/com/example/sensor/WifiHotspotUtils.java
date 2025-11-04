package com.example.sensor;

import static android.content.Context.CONNECTIVITY_SERVICE;
import static android.content.Context.WIFI_SERVICE;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.InterfaceAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * WiFi热点管理工具类
 * 用于控制热点的开启和关闭，以及获取热点信息和连接设备
 */
public class WifiHotspotUtils {
    private static final String TAG = "WifiHotspotUtils";
    private final Context context;
    private final WifiManager wifiManager;
    private final ConnectivityManager connectivityManager;

    public WifiHotspotUtils(Context context) {
        this.context = context;
        this.wifiManager = (WifiManager) context.getSystemService(WIFI_SERVICE);
        this.connectivityManager = (ConnectivityManager) context.getSystemService(CONNECTIVITY_SERVICE);
    }

    /**
     * 获取连接到热点的设备信息
     * @return 设备信息列表
     */
    public List<HashMap<String, String>> getConnectedApInfo() {
        List<HashMap<String, String>> devices = new ArrayList<>();
        
        try {
            // 1. 首先尝试读取ARP表（这是最可靠的方法）
            devices.addAll(getDevicesFromProcNetArp());
            
            // 2. 如果ARP表为空，尝试获取活动网络接口信息
            if (devices.isEmpty()) {
                devices.addAll(getDevicesFromNetworkInterfaces());
            }
            
            // 3. 使用NetworkInterface API检测热点接口（推荐方法）
            if (devices.isEmpty()) {
                Log.d(TAG, "使用NetworkInterface API检测热点接口信息");
                List<String> networkInterfaceDevices = getConnectedDevicesNetworkInterface();
                if (!networkInterfaceDevices.isEmpty()) {
                    // 将NetworkInterface API获取的信息转换为统一格式
                    for (int i = 0; i < networkInterfaceDevices.size() - 2; i += 3) {
                        HashMap<String, String> device = new HashMap<>();
                        // 提取IP地址
                        if (networkInterfaceDevices.get(i + 1).startsWith("IP地址: ")) {
                            device.put("name", networkInterfaceDevices.get(i + 1).substring(5));
                        }
                        // 提取MAC地址（如果有）
                        if (i + 2 < networkInterfaceDevices.size() && networkInterfaceDevices.get(i + 2).startsWith("MAC地址: ")) {
                            device.put("address", networkInterfaceDevices.get(i + 2).substring(7));
                        }
                        if (!device.isEmpty()) {
                            devices.add(device);
                        }
                    }
                }
            }
            
            // 4. 如果前三种方法都没找到设备，尝试主动扫描局域网
            if (devices.isEmpty()) {
                Log.d(TAG, "前三种方法未找到设备，开始主动扫描局域网");
                devices.addAll(scanLocalNetwork());
            }
            
            // 5. 过滤掉无效或本地设备
            List<HashMap<String, String>> filteredDevices = new ArrayList<>();
            for (HashMap<String, String> device : devices) {
                String ip = device.get("name");
                String mac = device.get("address");
                
                // 过滤掉无效IP和本地设备的特殊处理
                if (ip != null && !"0.0.0.0".equals(ip) && 
                    // 对于ping扫描到的设备，允许"未知MAC"
                    (mac != null && (!"00:00:00:00:00:00".equals(mac) && 
                     !"ff:ff:ff:ff:ff:ff".equals(mac.toLowerCase())) || "未知MAC".equals(mac))) {
                    filteredDevices.add(device);
                }
            }
            
            Log.d(TAG, "检测到的设备数量：" + filteredDevices.size());
            return filteredDevices;
        } catch (Exception e) {
            Log.e(TAG, "获取热点设备信息时出错", e);
            return new ArrayList<>();
        }
    }
    
    /**
     * 通过读取ARP表获取连接设备信息
     * @return 设备信息列表
     */
    private List<HashMap<String, String>> getDevicesFromProcNetArp() {
        List<HashMap<String, String>> connectedApInfo = new ArrayList<>();

        try {
            BufferedReader br = new BufferedReader(new FileReader("/proc/net/arp"));
            String line;
            // 跳过标题行
            br.readLine();

            while ((line = br.readLine()) != null) {
                String[] splitted = line.split(" +");
                HashMap<String, String> hashMap = new HashMap<>();

                //设备信息判断标准
                if (splitted.length >= 4 && splitted[3].contains(":") && !splitted[3].equals("00:00:00:00:00:00")) {
                    String ip = splitted[0];          //获取IP地址信息，代替设备名称
                    String address = splitted[3];     //获取Mac地址信息

                    hashMap.put("name", ip);
                    hashMap.put("address", address);

                    connectedApInfo.add(hashMap);
                    Log.d(TAG, "getDevicesFromProcNetArp()，获取连接到手机热点上的设备信息：" + Arrays.toString(splitted) + "    connectedApInfo：" + connectedApInfo.size());
                }
            }
            br.close();
        } catch (Exception e) {
            Log.e(TAG, "读取ARP表失败", e);
        }

        return connectedApInfo;
    }
    
    /**
     * 通过网络接口获取连接设备信息
     * @return 设备信息列表
     */
    private List<HashMap<String, String>> getDevicesFromNetworkInterfaces() {
        List<HashMap<String, String>> devices = new ArrayList<>();
        
        try {
            // 获取所有网络接口
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                
                // 过滤掉环回接口和非活动接口
                if (networkInterface.isLoopback() || !networkInterface.isUp()) {
                    continue;
                }
                
                // 获取接口的硬件地址（MAC地址）
                byte[] macBytes = networkInterface.getHardwareAddress();
                if (macBytes != null) {
                    StringBuilder macBuilder = new StringBuilder();
                    for (int i = 0; i < macBytes.length; i++) {
                        macBuilder.append(String.format("%02X", macBytes[i]));
                        if (i < macBytes.length - 1) {
                            macBuilder.append(":");
                        }
                    }
                    String macAddress = macBuilder.toString();
                    
                    // 获取接口的IP地址
                    Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                    while (addresses.hasMoreElements()) {
                        InetAddress address = addresses.nextElement();
                        if (!address.isLoopbackAddress() && address instanceof Inet4Address) {
                            HashMap<String, String> deviceInfo = new HashMap<>();
                            deviceInfo.put("name", address.getHostAddress());
                            deviceInfo.put("address", macAddress);
                            devices.add(deviceInfo);
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "通过网络接口获取设备信息失败", e);
        }
        
        return devices;
    }
    
    /**
     * 主动扫描局域网设备（使用ping方法）
     * 注意：这是一个比较消耗资源的操作，只在必要时调用
     * @return 发现的设备列表
     */
    private List<HashMap<String, String>> scanLocalNetwork() {
        List<HashMap<String, String>> devices = new ArrayList<>();
        
        try {
            // 获取设备的IP地址，用于确定网段
            String deviceIp = getDeviceIpAddress();
            if (deviceIp != null) {
                // 提取网段前缀（例如：192.168.43.x）
                String subnet = deviceIp.substring(0, deviceIp.lastIndexOf('.') + 1);
                
                // 创建线程池并发ping网段内的IP
                ExecutorService executor = Executors.newFixedThreadPool(254);
                CountDownLatch latch = new CountDownLatch(254);
                
                for (int i = 1; i <= 254; i++) {
                    final String ip = subnet + i;
                    
                    executor.execute(() -> {
                        try {
                            // 发送ping请求，超时设置为500ms
                            Process p = Runtime.getRuntime().exec("ping -c 1 -W 500 " + ip);
                            int status = p.waitFor();
                            
                            // 如果ping成功，尝试获取主机名
                            if (status == 0) {
                                InetAddress address = InetAddress.getByName(ip);
                                String hostname = address.getHostName();
                                
                                HashMap<String, String> deviceInfo = new HashMap<>();
                                deviceInfo.put("name", ip);
                                // 注意：通过ping无法直接获取MAC地址，这里留空
                                deviceInfo.put("address", "未知MAC");
                                
                                // 添加主机名信息
                                if (!ip.equals(hostname)) {
                                    deviceInfo.put("hostname", hostname);
                                }
                                
                                synchronized (devices) {
                                    devices.add(deviceInfo);
                                }
                            }
                        } catch (Exception e) {
                            // 忽略单个IP的错误
                        } finally {
                            latch.countDown();
                        }
                    });
                }
                
                // 等待所有ping操作完成，但最多等待3秒
                latch.await(3, TimeUnit.SECONDS);
                executor.shutdown();
            }
        } catch (Exception e) {
            Log.e(TAG, "扫描局域网设备失败", e);
        }
        
        return devices;
    }
    
    /**
     * 获取设备的IP地址
     * @return 设备的IP地址，或者null
     */
    private String getDeviceIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!address.isLoopbackAddress() && address instanceof Inet4Address) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            Log.e(TAG, "获取设备IP地址失败", e);
        }
        return null;
    }

    /**
     * 检查WiFi热点是否开启
     * @return 热点是否开启
     */
    public boolean isWifiHotspotEnabled() {
        try {
            Method method = wifiManager.getClass().getMethod("isWifiApEnabled");
            return (Boolean) method.invoke(wifiManager);
        } catch (Exception e) {
            Log.e(TAG, "检查热点状态失败", e);
            return false;
        }
    }

    /**
     * 获取当前WiFi热点配置
     * @return WiFi热点配置信息
     */
    public WifiConfiguration getWifiApConfiguration() {
        try {
            Method method = wifiManager.getClass().getMethod("getWifiApConfiguration");
            return (WifiConfiguration) method.invoke(wifiManager);
        } catch (Exception e) {
            Log.e(TAG, "获取热点配置失败", e);
            return null;
        }
    }

    /**
     * 设置WiFi热点配置
     * @param wifiConfig 热点配置
     * @return 是否设置成功
     */
    public boolean setWifiApConfiguration(WifiConfiguration wifiConfig) {
        try {
            Method method = wifiManager.getClass().getMethod("setWifiApConfiguration", WifiConfiguration.class);
            return (Boolean) method.invoke(wifiManager, wifiConfig);
        } catch (Exception e) {
            Log.e(TAG, "设置热点配置失败", e);
            return false;
        }
    }

    /**
     * 开启WiFi热点
     * @param wifiConfig 热点配置
     * @return 是否开启成功
     */
    public boolean enableWifiAp(WifiConfiguration wifiConfig) {
        try {
            // 先关闭WiFi
            if (wifiManager.isWifiEnabled()) {
                wifiManager.setWifiEnabled(false);
            }

            Method method = wifiManager.getClass().getMethod("setWifiApEnabled", WifiConfiguration.class, boolean.class);
            return (Boolean) method.invoke(wifiManager, wifiConfig, true);
        } catch (Exception e) {
            Log.e(TAG, "开启热点失败", e);
            return false;
        }
    }

    /**
     * 关闭WiFi热点
     * @return 是否关闭成功
     */
    public boolean disableWifiAp() {
        try {
            Method method = wifiManager.getClass().getMethod("setWifiApEnabled", WifiConfiguration.class, boolean.class);
            return (Boolean) method.invoke(wifiManager, null, false);
        } catch (Exception e) {
            Log.e(TAG, "关闭热点失败", e);
            return false;
        }
    }

    /**
     * 打开热点设置页面
     * @return 是否成功打开设置页面
     */
    public boolean openHotspotSettings() {
        try {
            // 尝试多种可能的热点设置Activity路径
            String[] possibleActivities = {
                    "com.android.settings.Settings$TetherSettingsActivity",
                    "com.android.settings.TetherSettings",
                    "com.android.settings.WirelessSettings"
            };

            for (String activityName : possibleActivities) {
                Intent intent = new Intent();
                intent.setClassName("com.android.settings", activityName);
                if (isIntentAvailable(intent)) {
                    context.startActivity(intent);
                    return true;
                }
            }

            // 如果上面的特定Activity都不可用，使用通用的无线设置
            Intent intent = new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "无法打开热点设置", e);
            return false;
        }
    }

    /**
     * 检查Intent是否可用
     * @param intent 要检查的Intent
     * @return Intent是否可用
     */
    private boolean isIntentAvailable(Intent intent) {
        PackageManager packageManager = context.getPackageManager();
        List<ResolveInfo> activities = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
        return activities.size() > 0;
    }

    /**
     * 使用NetworkInterface API获取连接设备信息（推荐方法）
     * @return 连接设备信息列表
     */
    public List<String> getConnectedDevicesNetworkInterface() {
        List<String> connectedDevices = new ArrayList<>();
        
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                
                // 检查是否是热点接口（通常以wlan、ap、p2p开头）
                if (networkInterface.getName().startsWith("wlan") || 
                    networkInterface.getName().startsWith("ap") || 
                    networkInterface.getName().contains("p2p")) {
                    
                    List<InterfaceAddress> interfaceAddresses = networkInterface.getInterfaceAddresses();
                    
                    for (InterfaceAddress addr : interfaceAddresses) {
                        InetAddress inetAddr = addr.getAddress();
                        if (inetAddr instanceof Inet4Address && !inetAddr.isLoopbackAddress()) {
                            String ip = inetAddr.getHostAddress();
                            String mac = getMacAddress(networkInterface);
                            
                            connectedDevices.add("热点接口: " + networkInterface.getName());
                            connectedDevices.add("IP地址: " + ip);
                            if (mac != null) {
                                connectedDevices.add("MAC地址: " + mac);
                            }
                        }
                    }
                }
            }
            
        } catch (SocketException e) {
            Log.e(TAG, "获取网络接口失败", e);
            connectedDevices.add("无法获取网络接口信息");
        }
        
        return connectedDevices;
    }
    
    /**
     * 从NetworkInterface获取MAC地址
     * @param networkInterface 网络接口
     * @return MAC地址字符串，或null
     */
    private String getMacAddress(NetworkInterface networkInterface) {
        try {
            byte[] macBytes = networkInterface.getHardwareAddress();
            if (macBytes != null) {
                StringBuilder sb = new StringBuilder();
                for (byte b : macBytes) {
                    sb.append(String.format("%02X:", b));
                }
                if (sb.length() > 0) {
                    sb.deleteCharAt(sb.length() - 1);
                }
                return sb.toString();
            }
        } catch (SocketException e) {
            Log.e(TAG, "获取MAC地址失败", e);
        }
        return null;
    }

    /**
     * 获取设备厂商信息（通过MAC地址前缀）
     * @param mac MAC地址
     * @return 设备厂商名称，如果无法识别则返回null
     */
    public String getDeviceManufacturerByMac(String mac) {
        try {
            // 简单的MAC地址厂商前缀映射
            HashMap<String, String> macPrefixes = new HashMap<>();
            macPrefixes.put("00:1B:44", "Apple");
            macPrefixes.put("00:1F:5B", "Apple");
            macPrefixes.put("00:22:41", "Apple");
            macPrefixes.put("00:23:12", "Apple");
            macPrefixes.put("3C:07:54", "Apple");
            macPrefixes.put("FC:FC:48", "Apple");
            macPrefixes.put("AC:DE:48", "Apple");
            macPrefixes.put("00:1A:E9", "Google");
            macPrefixes.put("00:1B:63", "Google");
            macPrefixes.put("00:1E:8C", "Google");
            macPrefixes.put("00:21:6B", "Google");
            macPrefixes.put("5C:51:88", "Xiaomi");
            macPrefixes.put("50:9A:4C", "Xiaomi");
            macPrefixes.put("60:6D:C7", "Huawei");
            macPrefixes.put("C0:EE:FB", "Huawei");
            macPrefixes.put("78:4F:43", "Samsung");
            macPrefixes.put("00:19:D2", "Samsung");

            // 检查MAC前缀
            if (mac != null && mac.length() >= 8) {
                String prefix = mac.substring(0, 8);
                return macPrefixes.getOrDefault(prefix, null);
            }
        } catch (Exception e) {
            Log.e(TAG, "获取设备厂商信息失败", e);
        }
        return null;
    }
}