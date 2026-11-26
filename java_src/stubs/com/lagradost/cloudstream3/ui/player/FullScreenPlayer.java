package com.lagradost.cloudstream3.ui.player;

import com.lagradost.cloudstream3.databinding.PlayerCustomLayoutBinding;

public class FullScreenPlayer extends AbstractPlayerFragment {
    protected final PlayerCustomLayoutBinding getPlayerBinding() {
        return null;
    }

    protected final boolean isLocked() {
        return false;
    }

    protected final boolean isShowing() {
        return false;
    }

    protected final void autoHide() {
    }

    public final void setSpeedFromMiniPanel(float speed) {
    }
}
