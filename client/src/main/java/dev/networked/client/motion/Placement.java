package dev.networked.client.motion;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Where something is and which way it faces, or the difference between two of those. */
record Placement(Vec3 position, float yaw, float pitch) {
    static final Placement ZERO = new Placement(Vec3.ZERO, 0, 0);

    static Placement of(Entity entity) {
        return new Placement(entity.position(), entity.getYRot(), entity.getXRot());
    }

    Placement plus(Placement other) {
        return new Placement(this.position.add(other.position), this.yaw + other.yaw, this.pitch + other.pitch);
    }

    /** Takes the short way around. */
    Placement minus(Placement other) {
        Vec3 way = this.position.subtract(other.position);
        float turn = Mth.wrapDegrees(this.yaw - other.yaw);

        return new Placement(way, turn, this.pitch - other.pitch);
    }

    Placement scale(double factor) {
        return new Placement(this.position.scale(factor), (float) (this.yaw * factor), (float) (this.pitch * factor));
    }

    Placement withPosition(Vec3 position) {
        return new Placement(position, this.yaw, this.pitch);
    }
}
