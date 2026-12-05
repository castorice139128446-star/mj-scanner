package org.campusscan.preview;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.io.UnsupportedEncodingException;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;

/** Local allowlisted QR recognition. Never trust arbitrary query parameters as navigation. */
public final class DeviceCode {
    public enum Service { PANGGUAI, XIAOLIAN, UJING }
    public final Service service;
    public final String key;
    public final String id;
    public final String canonical;

    private DeviceCode(Service service, String key, String id, String canonical) {
        this.service = service; this.key = key; this.id = id; this.canonical = canonical;
    }

    public static DeviceCode parse(String raw) {
        if (raw == null || raw.length() > 2048) throw new IllegalArgumentException("二维码内容无法识别");
        try {
            DeviceCode ujing = parseUjing(raw);
            if (ujing != null) return ujing;
            URI u = new URI(raw.trim());
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getRawUserInfo() != null ||
                (u.getPort() != -1 && u.getPort() != 443) || u.getRawFragment() != null) throw new IllegalArgumentException();
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("h5.qiekj.com") && u.getPath().equals("/skip")) {
                Map<String,String> q = new HashMap<>();
                if (u.getRawQuery() == null) throw new IllegalArgumentException();
                for (String pair : u.getRawQuery().split("&", -1)) {
                    if (pair.isEmpty()) continue;
                    String[] p = pair.split("=", 2);
                    String k = URLDecoder.decode(p[0], "UTF-8");
                    String v = p.length == 2 ? URLDecoder.decode(p[1], "UTF-8") : "";
                    if (q.putIfAbsent(k, v) != null) throw new IllegalArgumentException();
                }
                int count = 0; String key = "", id = "";
                for (String k : new String[]{"NQT","SN","IMEI"}) if (q.containsKey(k)) { count++; key=k; id=q.get(k); }
                if (count != 1) throw new IllegalArgumentException();
                boolean valid = key.equals("NQT") ? id.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") : id.matches("[0-9]{8,32}");
                if (!valid) throw new IllegalArgumentException();
                return new DeviceCode(Service.PANGGUAI,key,id,"https://h5.qiekj.com/skip?"+key+"="+id);
            }
            if (host.equals("www.xiaolianhb.com") && u.getPath().matches("/ad/xn[0-9]{1,20}") && u.getRawQuery() == null) {
                String id = u.getPath().substring(4);
                return new DeviceCode(Service.XIAOLIAN,"device",id,"https://www.xiaolianhb.com/ad/"+id);
            }
        } catch (Exception ignored) { }
        throw new IllegalArgumentException("暂不支持这个二维码。当前支持胖乖生活、智慧笑联和 U净的部分设备码。");
    }

    private static DeviceCode parseUjing(String raw) throws Exception {
        // The photographed legacy sticker contains a literal space in "& uuid=".
        URI u = new URI(raw.trim().replace("& uuid=", "&%20uuid="));
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals("q.ujing.com.cn") && !host.equals("app.littleswan.com")) return null;
        boolean https = "https".equalsIgnoreCase(u.getScheme());
        boolean http = "http".equalsIgnoreCase(u.getScheme());
        if ((!https && !http) || u.getRawUserInfo() != null || u.getRawFragment() != null ||
            (u.getPort() != -1 && u.getPort() != (https ? 443 : 80)) || u.getRawQuery() == null) throw new IllegalArgumentException();
        Map<String,String> q = new HashMap<>();
        for (String pair : u.getRawQuery().split("&", -1)) {
            if (pair.isEmpty()) continue;
            String[] p = pair.split("=", 2);
            String key = URLDecoder.decode(p[0], "UTF-8");
            String value = p.length == 2 ? URLDecoder.decode(p[1], "UTF-8") : "";
            if (q.putIfAbsent(key, value) != null) throw new IllegalArgumentException();
        }
        if (https && host.equals("q.ujing.com.cn") && u.getRawPath().equals("/ucqrc/index.html")) {
            String id = q.getOrDefault("cd", "");
            if (!id.matches("[0-9]{18}")) throw new IllegalArgumentException();
            return new DeviceCode(Service.UJING,"cd",id,"https://q.ujing.com.cn/ucqrc/index.html?cd="+id);
        }
        if (host.equals("app.littleswan.com") && u.getRawPath().equals("/u_download.html")) {
            boolean spaced = q.containsKey(" uuid");
            if (spaced && q.containsKey("uuid")) throw new IllegalArgumentException();
            String id = q.getOrDefault(spaced ? " uuid" : "uuid", "");
            if (!"Ujing".equals(q.get("type")) || !id.matches("[A-Za-z0-9]{20,64}")) throw new IllegalArgumentException();
            return new DeviceCode(Service.UJING,"uuid",id,(https ? "https" : "http")+
                "://app.littleswan.com/u_download.html?type=Ujing&"+(spaced ? " " : "")+"uuid="+id);
        }
        throw new IllegalArgumentException();
    }

    public String alipayDeviceUri() {
        if (service != Service.PANGGUAI) throw new IllegalStateException();
        // Matches the candidate branch observed in Pangguai 1.139.0; actual device eligibility needs testing.
        String query = key + "=" + id + "&fromApp=1&&keepUsing=1";
        try { return "alipays://platformapi/startapp?appId=2018072460764274&page=pages%2FskipNew%2FskipNew&query=" + URLEncoder.encode(query, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
}
