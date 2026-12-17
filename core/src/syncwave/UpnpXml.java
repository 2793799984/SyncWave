package syncwave;

import java.util.*;
import java.util.regex.*;

/** Fixed UPnP AV 1 service descriptions. Never evaluate DTDs, external entities or arbitrary XML. */
final class UpnpXml {
    static final String PRE = "<?xml version=\"1.0\" encoding=\"utf-8\"?>";
    static final String VERSION = "<specVersion><major>1</major><minor>0</minor></specVersion>";
    static final String DEVICE = "urn:schemas-upnp-org:device:MediaRenderer:1";
    static final String[] SERVICES = { "AVTransport", "RenderingControl", "ConnectionManager" };
    static final String SINK = "http-get:*:audio/mpeg:*,http-get:*:audio/mp4:*,http-get:*:audio/x-m4a:*,"
        + "http-get:*:audio/aac:*,http-get:*:audio/flac:*,http-get:*:audio/wav:*,http-get:*:audio/ogg:*";
    static String urn(String service) { return "urn:schemas-upnp-org:service:" + service + ":1"; }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    static String tag(String key, String value) {
        return "<" + key + ">" + escape(value) + "</" + key + ">";
    }

    static String field(String body, String key) {
        String tag = "(?:[\\w.-]+:)?" + Pattern.quote(key);
        Matcher m = Pattern.compile("<" + tag + "(?:\\s[^>]*)?>(.*?)</" + tag + "\\s*>", Pattern.DOTALL)
            .matcher(body);
        if (!m.find()) return "";
        String raw = m.group(1).trim();
        if (raw.startsWith("<![CDATA[") && raw.endsWith("]]>")) return raw.substring(9, raw.length() - 3);
        return raw.replace("&lt;", "<").replace("&gt;", ">").replace("&apos;", "'")
            .replace("&quot;", "\"").replace("&amp;", "&");
    }

    static String device(String uuid) {
        StringBuilder xml = new StringBuilder(PRE + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\">" + VERSION
            + "<device>" + tag("deviceType", DEVICE) + tag("friendlyName", "SyncWave · 同步音箱")
            + tag("manufacturer", "SyncWave") + tag("modelName", "SyncWave Room") + tag("UDN", uuid)
            + "<serviceList>");
        for (String s : SERVICES) {
            xml.append("<service>").append(tag("serviceType", urn(s)))
                .append(tag("serviceId", "urn:upnp-org:serviceId:" + s))
                .append(tag("SCPDURL", "/upnp/" + s + "/service.xml"))
                .append(tag("controlURL", "/upnp/" + s + "/control"))
                .append(tag("eventSubURL", "/upnp/" + s + "/events")).append("</service>");
        }
        return xml.append("</serviceList></device></root>").toString();
    }

    // A minus prefix denotes an input argument. A plus prefix denotes output.
    private static final String[][] ACTIONS = {
        { "SetAVTransportURI -InstanceID -CurrentURI -CurrentURIMetaData",
          "GetMediaInfo -InstanceID +NrTracks +MediaDuration +CurrentURI +CurrentURIMetaData +NextURI +NextURIMetaData +PlayMedium +RecordMedium +WriteStatus",
          "GetTransportInfo -InstanceID +CurrentTransportState +CurrentTransportStatus +CurrentSpeed",
          "GetPositionInfo -InstanceID +Track +TrackDuration +TrackMetaData +TrackURI +RelTime +AbsTime +RelCount +AbsCount",
          "GetDeviceCapabilities -InstanceID +PlayMedia +RecMedia +RecQualityModes",
          "GetTransportSettings -InstanceID +PlayMode +RecQualityMode",
          "GetCurrentTransportActions -InstanceID +Actions",
          "Stop -InstanceID", "Play -InstanceID -Speed", "Pause -InstanceID", "Seek -InstanceID -Unit -Target",
          "Next -InstanceID", "Previous -InstanceID" },
        { "GetVolume -InstanceID -Channel +CurrentVolume", "SetVolume -InstanceID -Channel -DesiredVolume",
          "GetMute -InstanceID -Channel +CurrentMute", "SetMute -InstanceID -Channel -DesiredMute",
          "ListPresets -InstanceID +CurrentPresetNameList", "SelectPreset -InstanceID -PresetName" },
        { "GetProtocolInfo +Source +Sink", "GetCurrentConnectionIDs +ConnectionIDs",
          "GetCurrentConnectionInfo -ConnectionID +RcsID +AVTransportID +ProtocolInfo +PeerConnectionManager +PeerConnectionID +Direction +Status" }
    };

    static boolean actionAllowed(String service, String action) {
        int index = Arrays.asList(SERVICES).indexOf(service);
        if (index < 0) return false;
        for (String s : ACTIONS[index]) if (s.startsWith(action + " ")) return true;
        return false;
    }

    static String scpd(String service) {
        int index = Arrays.asList(SERVICES).indexOf(service);
        StringBuilder x = new StringBuilder(PRE + "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">" + VERSION + "<actionList>");
        Set<String> variables = new LinkedHashSet<>();
        for (String spec : ACTIONS[index]) {
            String[] args = spec.split(" ");
            x.append("<action>").append(tag("name", args[0])).append("<argumentList>");
            for (int j = 1; j < args.length; j++) {
                String name = args[j].substring(1);
                String property = name.replaceFirst("^(Desired|Current)(Volume|Mute)$", "$2");
                variables.add(property);
                x.append("<argument>").append(tag("name", name))
                    .append(tag("direction", args[j].startsWith("-") ? "in" : "out"))
                    .append(tag("relatedStateVariable", property)).append("</argument>");
            }
            x.append("</argumentList></action>");
        }
        x.append("</actionList><serviceStateTable>");
        if (index != 2) variables.add("LastChange");
        for (String v : variables) {
            String type = v.equals("Volume") ? "ui2" : v.equals("Mute") ? "boolean"
                : v.matches("InstanceID|Track|NrTracks") ? "ui4" : v.matches(".*ID|.*Count") ? "i4" : "string";
            x.append("<stateVariable sendEvents=\"").append(v.equals("LastChange") ? "yes" : "no")
                .append("\">").append(tag("name", v)).append(tag("dataType", type));
            if (v.equals("Volume")) x.append("<allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange>");
            if (v.equals("Channel")) x.append("<allowedValueList><allowedValue>Master</allowedValue></allowedValueList>");
            x.append("</stateVariable>");
        }
        return x.append("</serviceStateTable></scpd>").toString();
    }

    static String soap(String service, String action, String response) {
        return envelope("<u:" + action + "Response xmlns:u=\"" + urn(service) + "\">" + response
                + "</u:" + action + "Response>");
    }
    static String fault(int code, String reason) {
        return envelope("<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>"
            + "<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\">" + tag("errorCode", "" + code)
            + tag("errorDescription", reason) + "</UPnPError></detail></s:Fault>");
    }

    private static String envelope(String xml) {
        return PRE + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
            + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
            + xml + "</s:Body></s:Envelope>";
    }

    static int parseTime(String s) {
        if (!s.matches("\\d{1,2}:\\d{2}:\\d{2}(?:\\.\\d+)?")) throw new IllegalArgumentException();
        String[] p = s.split(":");
        return (int) ((Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + Double.parseDouble(p[2])) * 1000);
    }
    static String time(double ms) {
        int s = (int) (ms / 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }
}
