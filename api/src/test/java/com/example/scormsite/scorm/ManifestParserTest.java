package com.example.scormsite.scorm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;

import org.junit.jupiter.api.Test;

import com.example.scormsite.scorm.ManifestParser.InvalidManifestException;
import com.example.scormsite.scorm.ManifestParser.Manifest;
import com.example.scormsite.scorm.ManifestParser.Sco;

class ManifestParserTest {

    private final ManifestParser parser = new ManifestParser();

    private Manifest parse(String xml) {
        return parser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void scorm12SingleSco() {
        Manifest m = parse("""
                <?xml version="1.0" encoding="UTF-8"?>
                <manifest identifier="m1" version="1.0"
                    xmlns="http://www.imsproject.org/xsd/imscp_rootv1p1p2"
                    xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_rootv1p2">
                  <metadata><schema>ADL SCORM</schema><schemaversion>1.2</schemaversion></metadata>
                  <organizations default="org1">
                    <organization identifier="org1">
                      <title>資訊安全基礎</title>
                      <item identifier="i1" identifierref="r1">
                        <title>第一章</title>
                        <adlcp:masteryscore>80</adlcp:masteryscore>
                        <adlcp:datafromlms>lang=zh</adlcp:datafromlms>
                        <adlcp:maxtimeallowed>00:30:00</adlcp:maxtimeallowed>
                        <adlcp:timelimitaction>exit,message</adlcp:timelimitaction>
                      </item>
                    </organization>
                  </organizations>
                  <resources>
                    <resource identifier="r1" type="webcontent" adlcp:scormtype="sco" href="index.html"/>
                  </resources>
                </manifest>""");
        assertThat(m.version()).isEqualTo("1.2");
        assertThat(m.title()).isEqualTo("資訊安全基礎");
        assertThat(m.scos()).containsExactly(
                new Sco("i1", "第一章", "index.html", "80", "lang=zh", "00:30:00", "exit,message", null));
    }

    @Test
    void scorm2004MultiScoWithBaseParametersAndSequencing() {
        Manifest m = parse("""
                <manifest identifier="m2" xmlns="http://www.imsglobal.org/xsd/imscp_v1p1"
                    xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_v1p3"
                    xmlns:imsss="http://www.imsglobal.org/xsd/imsss">
                  <metadata><schemaversion>2004 4th Edition</schemaversion></metadata>
                  <organizations default="B">
                    <organization identifier="A"><title>不是預設</title>
                      <item identifier="x" identifierref="r1"><title>x</title></item>
                    </organization>
                    <organization identifier="B"><title>兩個單元的課程</title>
                      <item identifier="module">
                        <title>模組</title>
                        <item identifier="u1" identifierref="r1" parameters="?page=1">
                          <title>單元一</title>
                          <adlcp:completionThreshold completedByMeasure="true" minProgressMeasure="0.8"/>
                          <imsss:sequencing>
                            <imsss:limitConditions attemptAbsoluteDurationLimit="PT1H"/>
                            <imsss:objectives>
                              <imsss:primaryObjective objectiveID="p" satisfiedByMeasure="true">
                                <imsss:minNormalizedMeasure>0.7</imsss:minNormalizedMeasure>
                              </imsss:primaryObjective>
                            </imsss:objectives>
                          </imsss:sequencing>
                        </item>
                        <item identifier="u2" identifierref="r2"><title>單元二</title></item>
                      </item>
                    </organization>
                  </organizations>
                  <resources xml:base="content/">
                    <resource identifier="r1" type="webcontent" adlcp:scormType="sco" xml:base="u1/" href="start.html?lang=zh"/>
                    <resource identifier="r2" type="webcontent" adlcp:scormType="sco" href="u2/index.html"/>
                    <resource identifier="shared" type="webcontent" adlcp:scormType="asset"/>
                  </resources>
                </manifest>""");
        assertThat(m.version()).isEqualTo("2004");
        assertThat(m.title()).isEqualTo("兩個單元的課程");
        assertThat(m.scos()).extracting(Sco::identifier).containsExactly("u1", "u2");
        Sco u1 = m.scos().get(0);
        assertThat(u1.launchHref()).isEqualTo("content/u1/start.html?lang=zh&page=1");
        assertThat(u1.masteryScore()).isEqualTo("0.7");
        assertThat(u1.maxTimeAllowed()).isEqualTo("PT1H");
        assertThat(u1.completionThreshold()).isEqualTo("0.8");
        assertThat(m.scos().get(1).launchHref()).isEqualTo("content/u2/index.html");
    }

    @Test
    void versionFromNamespaceWhenNoSchemaversion() {
        Manifest m = parse("""
                <manifest identifier="m" xmlns="http://www.imsproject.org/xsd/imscp_rootv1p1p2"
                    xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_rootv1p2">
                  <organizations default="o"><organization identifier="o"><title>T</title>
                    <item identifier="i" identifierref="r"><title>I</title></item></organization></organizations>
                  <resources><resource identifier="r" adlcp:scormtype="sco" href="a.html"/></resources>
                </manifest>""");
        assertThat(m.version()).isEqualTo("1.2");
    }

    @Test
    void rejectsDoctype() {
        assertThatThrownBy(() -> parse("""
                <?xml version="1.0"?>
                <!DOCTYPE manifest [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <manifest><metadata><schemaversion>&xxe;</schemaversion></metadata></manifest>"""))
                .isInstanceOf(InvalidManifestException.class);
    }

    @Test
    void rejectsItemPointingToMissingResource() {
        assertThatThrownBy(() -> parse("""
                <manifest xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_rootv1p2">
                  <metadata><schemaversion>1.2</schemaversion></metadata>
                  <organizations default="o"><organization identifier="o"><title>T</title>
                    <item identifier="i" identifierref="nope"><title>I</title></item></organization></organizations>
                  <resources/>
                </manifest>"""))
                .isInstanceOf(InvalidManifestException.class)
                .hasMessageContaining("nope");
    }

    @Test
    void rejectsUnknownVersion() {
        assertThatThrownBy(() -> parse("""
                <manifest><organizations/><resources><resource identifier="r" href="a.html"/></resources></manifest>"""))
                .isInstanceOf(InvalidManifestException.class)
                .hasMessageContaining("版本");
    }

    @Test
    void launchFileLookup() {
        Map<String, ZipEntry> files = Map.of(
                "index.html", new ZipEntry("index.html"),
                "第 1 章/start.html", new ZipEntry("第 1 章/start.html"));
        assertThat(PackageService.launchFileExists("index.html?x=1#top", files)).isTrue();
        assertThat(PackageService.launchFileExists("./a/../index.html", files)).isTrue();
        assertThat(PackageService.launchFileExists("%E7%AC%AC%201%20%E7%AB%A0/start.html", files)).isTrue();
        assertThat(PackageService.launchFileExists("第 1 章/start.html", files)).isTrue();
        assertThat(PackageService.launchFileExists("../index.html", files)).isFalse();
        assertThat(PackageService.launchFileExists("https://example.com/index.html", files)).isFalse();
        assertThat(PackageService.launchFileExists("missing.html", files)).isFalse();
    }

    @Test
    void safePath() {
        assertThat(SafePath.isSafe("a/b/c.html")).isTrue();
        assertThat(SafePath.isSafe("中文/檔案 1.html")).isTrue();
        assertThat(SafePath.isSafe("../etc/passwd")).isFalse();
        assertThat(SafePath.isSafe("a/../../b")).isFalse();
        assertThat(SafePath.isSafe("/abs")).isFalse();
        assertThat(SafePath.isSafe("a\\b")).isFalse();
        assertThat(SafePath.isSafe("c:/x")).isFalse();
        assertThat(SafePath.isSafe("a//b")).isFalse();
    }
}
