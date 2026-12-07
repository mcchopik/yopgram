import android.graphics.Canvas;
import android.graphics.RenderNode;
import org.telegram.ui.Components.blur3.RenderNodeWithHash;
import org.telegram.ui.Components.blur3.capture.IBlur3Hash;

public final class YopgramRenderNodeTest {
    private static final class Renderer implements RenderNodeWithHash.Renderer {
        long hash;
        int renders;
        boolean unsupported;
        boolean fail;

        @Override public void renderNodeCalculateHash(IBlur3Hash builder) {
            if (unsupported) builder.unsupported();
            else builder.add(hash);
        }

        @Override public void renderNodeUpdateDisplayList(Canvas canvas) {
            renders++;
            if (fail) throw new IllegalStateException("Simulated drawing failure");
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) {
        Renderer renderer = new Renderer();
        RenderNode node = new RenderNode("test");
        RenderNodeWithHash cache = new RenderNodeWithHash(node, renderer);
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 1);
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 1);
        cache.invalidate();
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 2); // zero is a valid content hash
        node.setPosition(0, 0, 80, 40);
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 3);
        renderer.hash = 42;
        renderer.fail = true;
        try {
            cache.updateDisplayListIfNeeded();
            throw new AssertionError();
        } catch (IllegalStateException expected) {
            check(node.beginCount == node.endCount);
        }
        renderer.fail = false;
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 5); // a failed recording must be retried
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 5);
        renderer.unsupported = true;
        cache.updateDisplayListIfNeeded();
        cache.updateDisplayListIfNeeded();
        check(renderer.renders == 7);
        check(node.beginCount == node.endCount);
        System.out.println("Render cache reuse, invalidation, resize and exception recovery checks passed");
    }
}
