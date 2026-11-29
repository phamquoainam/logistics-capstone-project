package com.elogistic.backend.testsupport;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class DockerIamLocalRuntimeTests {
    @Test void modeIsExplicitAndCannotConvertAnExistingPreview(){
        assertFalse(DockerIamLocalRuntime.parseStaffMode("false"));assertTrue(DockerIamLocalRuntime.parseStaffMode("true"));
        for(String invalid:new String[]{"yes","TRUE"," true","","LOCAL"})assertThrows(IllegalArgumentException.class,()->DockerIamLocalRuntime.parseStaffMode(invalid));
        DockerIamLocalRuntime.requirePreviewMode(false,false);DockerIamLocalRuntime.requirePreviewMode(true,true);
        assertThrows(IllegalStateException.class,()->DockerIamLocalRuntime.requirePreviewMode(true,false));assertThrows(IllegalStateException.class,()->DockerIamLocalRuntime.requirePreviewMode(false,true));
    }
}
