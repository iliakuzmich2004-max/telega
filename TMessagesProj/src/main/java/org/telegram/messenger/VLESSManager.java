package org.telegram.messenger;

import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import libXray.LibXray;

public class VLESSManager {

    private static final String TAG = "VLESSManager";

    private static volatile VLESSManager instance;

    private int localPort = 0;
    private boolean running = false;

    private VLESSManager() {}

    public static VLESSManager getInstance() {
        if (instance == null) {
            synchronized (VLESSManager.class) {
                if (instance == null) {
                    instance = new VLESSManager();
                }
            }
        }
        return instance;
    }

    /**
     * Start Xray with the given vless:// link.
     * Returns the local SOCKS5 port, or -1 on error.
     */
    public synchronized int start(String vlessLink) {
        if (vlessLink == null || !vlessLink.startsWith("vless://")) {
            Log.e(TAG, "Invalid vless link: " + vlessLink);
            return -1;
        }

        if (running) {
            stop();
        }

        try {
            // 1. Get a free port
            int port = getFreePort();
            if (port <= 0) {
                Log.e(TAG, "Could not get free port");
                return -1;
            }

            // 2. Convert vless:// link to Xray JSON (parses the outbound)
            String outboundConfigJson = convertVlessLink(vlessLink);
            if (outboundConfigJson == null) {
                Log.e(TAG, "Could not convert vless link to Xray JSON");
                return -1;
            }

            // 3. Build full Xray config: SOCKS5 inbound + VLESS outbound
            String fullConfig = buildFullConfig(outboundConfigJson, port);

            // 4. Create the base64-encoded request for RunXrayFromJSON
            String base64Request = LibXray.newXrayRunFromJSONRequest("", "", fullConfig);

            // 5. Start Xray
            String result = LibXray.runXrayFromJSON(base64Request);
            if (!isSuccess(result)) {
                String err = getError(result);
                Log.e(TAG, "Xray start failed: " + err);
                return -1;
            }

            localPort = port;
            running = true;
            Log.i(TAG, "Xray started on SOCKS5 port " + port);
            return port;

        } catch (Exception e) {
            Log.e(TAG, "Exception starting Xray: " + e.getMessage());
            return -1;
        }
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        try {
            LibXray.stopXray();
        } catch (Exception e) {
            Log.e(TAG, "Exception stopping Xray: " + e.getMessage());
        }
        running = false;
        localPort = 0;
        Log.i(TAG, "Xray stopped");
    }

    public boolean isRunning() {
        return running;
    }

    public int getLocalPort() {
        return localPort;
    }

    // --- Private helpers ---

    private int getFreePort() {
        try {
            String result = LibXray.getFreePorts(1);
            // result is base64({success, data:{ports:[N]}, error})
            String json = decodeBase64Response(result);
            JSONObject obj = new JSONObject(json);
            if (!obj.optBoolean("success", false)) {
                return -1;
            }
            JSONObject data = obj.optJSONObject("data");
            if (data == null) return -1;
            JSONArray ports = data.optJSONArray("ports");
            if (ports == null || ports.length() == 0) return -1;
            return ports.getInt(0);
        } catch (Exception e) {
            Log.e(TAG, "getFreePort error: " + e.getMessage());
            return -1;
        }
    }

    /**
     * Calls convertShareLinksToXrayJson with the vless:// link.
     * Returns the "data" JSON object as string (the conf.Config JSON),
     * or null on error.
     */
    private String convertVlessLink(String vlessLink) {
        try {
            // Input: base64(vlessLink)
            String input = Base64.encodeToString(vlessLink.getBytes("UTF-8"), Base64.NO_WRAP);
            String result = LibXray.convertShareLinksToXrayJson(input);
            String json = decodeBase64Response(result);
            JSONObject obj = new JSONObject(json);
            if (!obj.optBoolean("success", false)) {
                Log.e(TAG, "convertShareLinksToXrayJson failed: " + obj.optString("error"));
                return null;
            }
            JSONObject data = obj.optJSONObject("data");
            if (data == null) {
                Log.e(TAG, "convertShareLinksToXrayJson: no data field");
                return null;
            }
            return data.toString();
        } catch (Exception e) {
            Log.e(TAG, "convertVlessLink error: " + e.getMessage());
            return null;
        }
    }

    /**
     * Combines the outbound config JSON (from convertShareLinksToXrayJson)
     * with a SOCKS5 inbound on 127.0.0.1:port.
     */
    private String buildFullConfig(String outboundConfigJson, int port) throws Exception {
        JSONObject config = new JSONObject(outboundConfigJson);

        // Add SOCKS5 inbound
        JSONObject inbound = new JSONObject();
        inbound.put("port", port);
        inbound.put("listen", "127.0.0.1");
        inbound.put("protocol", "socks");
        JSONObject socksSettings = new JSONObject();
        socksSettings.put("auth", "noauth");
        socksSettings.put("udp", false);
        inbound.put("settings", socksSettings);

        JSONArray inbounds = new JSONArray();
        inbounds.put(inbound);
        config.put("inbounds", inbounds);

        // Ensure there's a log section (suppress verbose logging)
        if (!config.has("log")) {
            JSONObject log = new JSONObject();
            log.put("loglevel", "warning");
            config.put("log", log);
        }

        return config.toString();
    }

    private String decodeBase64Response(String base64) throws Exception {
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
        return new String(bytes, "UTF-8");
    }

    private boolean isSuccess(String base64Result) {
        try {
            String json = decodeBase64Response(base64Result);
            JSONObject obj = new JSONObject(json);
            return obj.optBoolean("success", false);
        } catch (Exception e) {
            return false;
        }
    }

    private String getError(String base64Result) {
        try {
            String json = decodeBase64Response(base64Result);
            JSONObject obj = new JSONObject(json);
            return obj.optString("error", "unknown error");
        } catch (Exception e) {
            return e.getMessage();
        }
    }
}
