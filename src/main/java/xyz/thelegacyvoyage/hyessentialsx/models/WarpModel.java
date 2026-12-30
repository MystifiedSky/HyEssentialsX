package xyz.thelegacyvoyage.hyessentialsx.models;

import javax.annotation.Nonnull;
import java.util.Objects;

public final class WarpModel {

    private String name;
    private String creator;
    private String description;
    private long createdAt;
    public String creator() { return creator==null?"-":creator; }
    public String description() { return description==null?"":description; }
    public long createdAt() { return createdAt; }
    public void describe(String text) { description=text; }
    public WarpModel createdBy(String player) {
        creator=player;
        createdAt=System.currentTimeMillis();
        return this;
    }
    private String worldName;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;

    @SuppressWarnings("unused")
    public WarpModel() {}

    public WarpModel(@Nonnull String name,
                     @Nonnull String worldName,
                     double x, double y, double z,
                     float yaw, float pitch) {
        this.name = Objects.requireNonNull(name, "name");
        this.worldName = Objects.requireNonNull(worldName, "worldName");
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    @Nonnull
    public String getName() {
        return name;
    }

    @Nonnull
    public String getWorldName() {
        return worldName;
    }

    public double getX() {
        return x;
    }

    public double x() {
        return getX();
    }

    public double getY() {
        return y;
    }

    public double y() {
        return getY();
    }

    public double getZ() {
        return z;
    }

    public double z() {
        return getZ();
    }

    public float getYaw() {
        return yaw;
    }

    public float yaw() {
        return getYaw();
    }

    public float getPitch() {
        return pitch;
    }

    public float pitch() {
        return getPitch();
    }
}

