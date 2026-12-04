package com.bbbot.autoplayer.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ForegroundEvidenceTest {
    private static final String GAME = "com.block.juggle";

    @Test
    public void recognisesWindowManagerFocusAcrossAndroidFormats() {
        assertEquals(ForegroundEvidence.Verdict.GAME, ForegroundEvidence.parse(
                "mCurrentFocus=Window{42 u0 com.block.juggle/com.unity3d.player.UnityPlayerActivity}",
                GAME));
        assertEquals(ForegroundEvidence.Verdict.GAME, ForegroundEvidence.parse(
                "mFocusedApp=ActivityRecord{aa u0 com.block.juggle/.MainActivity t315}", GAME));
    }

    @Test
    public void recognisesActivityAndInputFocusFormats() {
        assertEquals(ForegroundEvidence.Verdict.GAME, ForegroundEvidence.parse(
                "topResumedActivity=ActivityRecord{a1 u0 com.block.juggle/.MainActivity}", GAME));
        assertEquals(ForegroundEvidence.Verdict.GAME, ForegroundEvidence.parse(
                "FocusedApplication: name='ActivityRecord{b2 u0 com.block.juggle/.MainActivity}'",
                GAME));
    }

    @Test
    public void explicitOtherAppIsNotConfusedWithUnknownOutput() {
        assertEquals(ForegroundEvidence.Verdict.OTHER_APP, ForegroundEvidence.parse(
                "mCurrentFocus=Window{9 u0 com.android.launcher/.Launcher}", GAME));
        assertEquals(ForegroundEvidence.Verdict.UNKNOWN, ForegroundEvidence.parse(
                "WINDOW MANAGER DISPLAY CONTENTS", GAME));
        assertEquals(ForegroundEvidence.Verdict.UNKNOWN, ForegroundEvidence.parse(
                "mCurrentFocus=null\nmFocusedApp=<none>", GAME));
        assertEquals(ForegroundEvidence.Verdict.UNKNOWN,
                ForegroundEvidence.parse("", GAME));
    }

    @Test
    public void currentWindowOverridesGameFocusedBehindSystemUi() {
        String evidence = "mCurrentFocus=Window{1 u0 com.android.systemui/.StatusBar}\n"
                + "mFocusedApp=ActivityRecord{2 u0 com.block.juggle/.MainActivity}";
        assertEquals(ForegroundEvidence.Verdict.OTHER_APP,
                ForegroundEvidence.parse(evidence, GAME));
    }

    @Test
    public void rejectsPackagePrefixCollisionButAcceptsGameProcessSuffix() {
        assertEquals(ForegroundEvidence.Verdict.OTHER_APP, ForegroundEvidence.parse(
                "mCurrentFocus=Window{1 u0 com.block.juggle.fake/.Fake}", GAME));
        assertEquals(ForegroundEvidence.Verdict.GAME, ForegroundEvidence.parse(
                "mCurrentFocus=Window{2 u0 com.block.juggle:unity/.Player}", GAME));
    }
}
