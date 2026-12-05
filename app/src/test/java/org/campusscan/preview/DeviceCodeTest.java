package org.campusscan.preview;
import org.junit.Test;
import static org.junit.Assert.*;

public class DeviceCodeTest {
    private static final String NQT="11d03c1e-5bf5-4631-9fbf-c588033dbbde";
    private static final String BASE="https://h5.qiekj.com/skip?";
    @Test public void realDevicePhotosAndCanonicalQuery() {
        DeviceCode d=DeviceCode.parse(BASE+"NQT="+NQT);
        assertEquals(DeviceCode.Service.PANGGUAI,d.service);assertEquals(NQT,d.id);
        assertEquals("867369072153449",DeviceCode.parse(BASE+"SN=867369072153449").id);
        assertEquals(DeviceCode.Service.XIAOLIAN,DeviceCode.parse("https://www.xiaolianhb.com/ad/xn2099583").service);
        assertTrue(d.alipayDeviceUri().contains("query=NQT%3D"+NQT+"%26fromApp%3D1%26%26keepUsing%3D1"));
    }
    @Test public void untrustedQueryIsNotForwarded(){
        DeviceCode d=DeviceCode.parse(BASE+"NQT="+NQT+"&redirect=https://evil.example&isShowAd=false");
        assertFalse(d.canonical.contains("redirect"));assertFalse(d.alipayDeviceUri().contains("evil"));assertFalse(d.alipayDeviceUri().contains("isShowAd"));
    }
    @Test public void misleadingDomainsSchemesAndMalformedCodesAreRejected(){
        for(String bad:new String[]{null,"", "javascript:alert(1)","intent://scan#Intent;end", "http://h5.qiekj.com/skip?SN=867369072153449", "https://h5.qiekj.com.evil.example/skip?SN=867369072153449", "https://h5.qiekj.com@evil.example/skip?SN=867369072153449", BASE+"SN=12345678&SN=87654321",BASE+"NQT="+NQT+"&SN=12345678",BASE+"SN=12345678%26other%3D1",BASE+"NQT=not-a-uuid",BASE+"SN=%ZZ", "https://www.xiaolianhb.com/ad/xn2099583?redirect=evil", "https://h5.qiekj.com:444/skip?SN=12345678",BASE+"SN=12345678#fragment"}) {
            try{DeviceCode.parse(bad);fail("Accepted unsafe input: "+bad);}catch(IllegalArgumentException expected){}
        }
    }
    @Test public void providedUjingCodesAndLegacySpaceAreRecognized(){
        String washer="https://q.ujing.com.cn/ucqrc/index.html?cd=760402230903001145";
        String shoe="http://app.littleswan.com/u_download.html?type=Ujing& uuid=0000000000000A0007555202301030297106";
        DeviceCode w=DeviceCode.parse(washer),s=DeviceCode.parse(shoe);
        assertEquals(DeviceCode.Service.UJING,w.service);assertEquals(DeviceCode.Service.UJING,s.service);
        assertEquals(washer,w.canonical);assertEquals(shoe,s.canonical);
        assertEquals("0000000000000A0007555202301030297106",s.id);
        assertEquals(s.canonical,DeviceCode.parse(shoe.replace("& uuid=","&%20uuid=")).canonical);
        try{w.alipayDeviceUri();fail("Ujing must not use the Alipay route");}catch(IllegalStateException expected){}
    }
    @Test public void otherUjingIdentifiersDoNotNeedAnInternalDeviceRegistry(){
        for(String qr:new String[]{"https://q.ujing.com.cn/ucqrc/index.html?cd=123456789012345678", "https://app.littleswan.com/u_download.html?type=Ujing&uuid=0000000000000A0000000000000000000000"}){
            assertEquals(DeviceCode.Service.UJING,DeviceCode.parse(qr).service);
        }
    }
    @Test public void malformedAndAmbiguousUjingIdentifiersAreRejected(){
        String modern="https://q.ujing.com.cn/ucqrc/index.html?";
        String legacy="http://app.littleswan.com/u_download.html?type=Ujing&";
        String id="0000000000000A0007555202301030297106";
        for(String bad:new String[]{modern+"cd=1234",modern+"cd=760402230903001145&%63d=123456789012345678",modern+"cd=760402230903001145%26redirect%3Dx",modern.replace("q.ujing.com.cn","q.ujing.com.cn.evil.example")+"cd=760402230903001145",modern.replace("https:","http:")+"cd=760402230903001145",legacy+"uuid="+id+"& uuid="+id,legacy+"uuid="+id+"#x",legacy.replace("type=Ujing","type=Other")+"uuid="+id}){
            try{DeviceCode.parse(bad);fail("Accepted unsafe input: "+bad);}catch(IllegalArgumentException expected){}
        }
    }
}
