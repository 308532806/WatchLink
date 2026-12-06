package io.github.watchlink.healthsync;

import org.junit.Test;
import static org.junit.Assert.*;

public class EcgSourceResultTest {
    @Test public void translatesOnlyHuaweiAnalysisCodes() {
        assertEquals("窦性心律",EcgSourceResult.label(1));
        assertEquals("房性早搏",EcgSourceResult.label(2));
        assertEquals("室性早搏",EcgSourceResult.label(4));
        assertEquals("房颤",EcgSourceResult.label(8));
        for(long code:new long[]{16,32,64,128})assertEquals("不确定",EcgSourceResult.label(code));
    }
    @Test public void missingOrUnknownResultsNeverImplyNormalOrAnExpertReport() {
        for(long code:new long[]{0,-1,3,256,0x100000001L,Long.MAX_VALUE})
            assertEquals("未提供分析结果",EcgSourceResult.label(code));
    }
}
