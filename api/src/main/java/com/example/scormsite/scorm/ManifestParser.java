package com.example.scormsite.scorm;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * 解析 imsmanifest.xml（SCORM 1.2、2004）。
 * <p>
 * 取出版本、課程名稱，以及預設 organization 底下每個可播放的 item（SCO）：進入頁與 LMS 要提供給課程的設定。
 * 不處理 2004 的 sequencing 規則（課程目錄就是 item 的順序）。
 * 用 JDK 內建的 XML 解析器，關掉 DTD 與外部實體（防 XXE），不加任何依賴。
 */
public final class ManifestParser {

    private static final String XML_NS = XMLConstants.XML_NS_URI;

    public record Manifest(String version, String title, List<Sco> scos) {
    }

    /**
     * @param launchHref          相對套件根目錄的進入頁，已含 xml:base 與 item 的 parameters
     * @param masteryScore        1.2 是 0–100 的 masteryscore；2004 是 0–1 的 scaled passing score
     * @param launchData          adlcp:datafromlms / dataFromLMS，給 cmi.launch_data
     * @param maxTimeAllowed      1.2 的 maxtimeallowed；2004 的 attemptAbsoluteDurationLimit
     * @param completionThreshold 只有 2004
     */
    public record Sco(String identifier, String title, String launchHref, String masteryScore, String launchData,
            String maxTimeAllowed, String timeLimitAction, String completionThreshold) {
    }

    public static class InvalidManifestException extends RuntimeException {
        public InvalidManifestException(String message) {
            super(message);
        }
    }

    public Manifest parse(InputStream in) {
        Document doc = parseSecurely(in);
        Element manifest = doc.getDocumentElement();
        if (!"manifest".equals(manifest.getLocalName())) {
            throw new InvalidManifestException("imsmanifest.xml 的根元素不是 manifest");
        }
        String version = detectVersion(manifest);

        Element resources = child(manifest, "resources");
        if (resources == null) {
            throw new InvalidManifestException("imsmanifest.xml 缺少 resources");
        }
        Map<String, Element> resourceById = new HashMap<>();
        for (Element r : children(resources, "resource")) {
            resourceById.put(r.getAttribute("identifier"), r);
        }
        String base = attr(manifest, XML_NS, "base") + attr(resources, XML_NS, "base");

        List<Sco> scos = new ArrayList<>();
        String title = null;
        Element organizations = child(manifest, "organizations");
        Element organization = organizations == null ? null : defaultOrganization(organizations);
        if (organization != null) {
            title = text(child(organization, "title"));
            collectItems(organization, version, resourceById, base, scos);
        }
        if (scos.isEmpty()) {
            // 沒有 organization（只有 resources 的套件）：播放第一個有 href 的 SCO
            for (Element r : children(resources, "resource")) {
                if (isSco(r) && !r.getAttribute("href").isBlank()) {
                    String id = r.getAttribute("identifier");
                    scos.add(new Sco(id, id, base + attr(r, XML_NS, "base") + r.getAttribute("href"),
                            null, null, null, null, null));
                    break;
                }
            }
        }
        if (scos.isEmpty()) {
            throw new InvalidManifestException("imsmanifest.xml 裡找不到可以播放的課程（SCO）");
        }
        if (title == null || title.isBlank()) {
            title = scos.get(0).title();
        }
        return new Manifest(version, title, List.copyOf(scos));
    }

    private static Document parseSecurely(InputStream in) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new InputSource(in));
        } catch (Exception e) {
            throw new InvalidManifestException("imsmanifest.xml 無法解析：" + e.getMessage());
        }
    }

    /** 先看 metadata/schemaversion；沒寫的話看根元素宣告的 namespace。 */
    static String detectVersion(Element manifest) {
        Element metadata = child(manifest, "metadata");
        String sv = metadata == null ? null : text(child(metadata, "schemaversion"));
        if (sv != null) {
            String v = sv.toLowerCase(Locale.ROOT);
            if (v.equals("1.2")) {
                return "1.2";
            }
            if (v.startsWith("2004") || v.contains("cam 1.3")) {
                return "2004";
            }
        }
        StringBuilder declared = new StringBuilder();
        NamedNodeMap attrs = manifest.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (a.getNodeName().startsWith("xmlns") || "schemaLocation".equals(a.getLocalName())) {
                declared.append(a.getNodeValue()).append(' ');
            }
        }
        String all = declared.toString();
        if (all.contains("adlcp_v1p3") || all.contains("imsss") || all.contains("adlseq")) {
            return "2004";
        }
        if (all.contains("adlcp_rootv1p2") || all.contains("imscp_rootv1p1p2")) {
            return "1.2";
        }
        throw new InvalidManifestException("判斷不出 SCORM 版本（只支援 1.2 與 2004）");
    }

    private static Element defaultOrganization(Element organizations) {
        List<Element> orgs = children(organizations, "organization");
        if (orgs.isEmpty()) {
            return null;
        }
        String def = organizations.getAttribute("default");
        return orgs.stream().filter(o -> o.getAttribute("identifier").equals(def)).findFirst().orElse(orgs.get(0));
    }

    /** 依文件順序走過所有 item；有 identifierref 的就是可播放的 SCO（或 asset）。 */
    private static void collectItems(Element parent, String version, Map<String, Element> resourceById, String base,
            List<Sco> out) {
        for (Element item : children(parent, "item")) {
            String ref = item.getAttribute("identifierref");
            if (!ref.isEmpty()) {
                Element res = resourceById.get(ref);
                if (res == null) {
                    throw new InvalidManifestException("item「" + item.getAttribute("identifier") + "」指到不存在的 resource「" + ref + "」");
                }
                String href = res.getAttribute("href");
                if (href.isBlank()) {
                    throw new InvalidManifestException("resource「" + ref + "」沒有 href");
                }
                String launch = appendParameters(base + attr(res, XML_NS, "base") + href, item.getAttribute("parameters"));
                String title = text(child(item, "title"));
                out.add(new Sco(
                        item.getAttribute("identifier"),
                        title == null || title.isBlank() ? ref : title,
                        launch,
                        masteryScore(version, item),
                        text(adlChild(item, "datafromlms")),
                        maxTimeAllowed(version, item),
                        text(adlChild(item, "timelimitaction")),
                        "2004".equals(version) ? completionThreshold(item) : null));
            }
            collectItems(item, version, resourceById, base, out);
        }
    }

    /** 1.2 是 adlcp:scormtype，2004 是 adlcp:scormType；沒寫的當成 SCO。 */
    private static boolean isSco(Element resource) {
        NamedNodeMap attrs = resource.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (a.getLocalName() != null && a.getLocalName().equalsIgnoreCase("scormtype")) {
                return "sco".equalsIgnoreCase(a.getNodeValue().strip());
            }
        }
        return true;
    }

    /** item 的 parameters 接在 href 後面；href 已經有 ? 時，把 parameters 開頭的 ? 換成 &。 */
    static String appendParameters(String href, String parameters) {
        if (parameters == null || parameters.isBlank()) {
            return href;
        }
        String p = parameters.strip();
        if (p.startsWith("#")) {
            return href + p;
        }
        if (p.startsWith("?")) {
            p = p.substring(1);
        }
        return href + (href.contains("?") ? "&" : "?") + p;
    }

    private static String masteryScore(String version, Element item) {
        if ("1.2".equals(version)) {
            return text(adlChild(item, "masteryscore"));
        }
        // 2004：primaryObjective 設 satisfiedByMeasure=true 時，minNormalizedMeasure 就是及格門檻（預設 1.0）
        Element seq = adlChild(item, "sequencing");
        Element objectives = seq == null ? null : adlChild(seq, "objectives");
        Element primary = objectives == null ? null : adlChild(objectives, "primaryObjective");
        if (primary == null || !"true".equals(primary.getAttribute("satisfiedByMeasure"))) {
            return null;
        }
        String min = text(adlChild(primary, "minNormalizedMeasure"));
        return min == null ? "1.0" : min;
    }

    private static String maxTimeAllowed(String version, Element item) {
        if ("1.2".equals(version)) {
            return text(adlChild(item, "maxtimeallowed"));
        }
        Element seq = adlChild(item, "sequencing");
        Element limits = seq == null ? null : adlChild(seq, "limitConditions");
        if (limits == null) {
            return null;
        }
        String v = limits.getAttribute("attemptAbsoluteDurationLimit");
        return v.isBlank() ? null : v.strip();
    }

    /** 3rd Edition 寫在元素內容；4th Edition 改成 completedByMeasure + minProgressMeasure 屬性。 */
    private static String completionThreshold(Element item) {
        Element ct = adlChild(item, "completionThreshold");
        if (ct == null) {
            return null;
        }
        String content = text(ct);
        if (content != null && !content.isBlank()) {
            return content;
        }
        if ("true".equals(ct.getAttribute("completedByMeasure"))) {
            String min = ct.getAttribute("minProgressMeasure");
            return min.isBlank() ? "1.0" : min.strip();
        }
        return null;
    }

    /** item 底下的直接子元素，比對 local name 不分大小寫（1.2 與 2004 的大小寫不一樣）。 */
    private static Element adlChild(Element parent, String localName) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getLocalName() != null && e.getLocalName().equalsIgnoreCase(localName)) {
                return e;
            }
        }
        return null;
    }

    private static Element child(Element parent, String localName) {
        List<Element> list = children(parent, localName);
        return list.isEmpty() ? null : list.get(0);
    }

    private static List<Element> children(Element parent, String localName) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName.equals(e.getLocalName())) {
                out.add(e);
            }
        }
        return out;
    }

    private static String text(Element e) {
        if (e == null) {
            return null;
        }
        String t = e.getTextContent().strip();
        return t.isEmpty() ? null : t;
    }

    private static String attr(Element e, String ns, String localName) {
        String v = e.getAttributeNS(ns, localName);
        return v == null ? "" : v;
    }
}
