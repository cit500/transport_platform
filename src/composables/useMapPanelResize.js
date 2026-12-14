import { onBeforeUnmount, onMounted, ref } from 'vue';

/** 地图与底栏共用的高度控制；兼容 autofit.js 缩放并清理监听。 */
export function useMapPanelResize(container, mapRef, initialHeight = 230) {
    const bottomHeight = ref(initialHeight);
    const maxHeight = ref(500);
    let observer, activePointer = null, handle = null, frame;
    function getScale() {
        const el = container.value;
        if (!el || !el.offsetHeight) return 1;
        const scale = el.getBoundingClientRect().height / el.offsetHeight;
        return Number.isFinite(scale) && scale > 0.1 ? scale : 1;
    }
    function update(value) {
        const el = container.value;
        const height = el?.offsetHeight || el?.getBoundingClientRect().height || 500;
        maxHeight.value = Math.max(120, Math.min(height * .65, height - 180));
        bottomHeight.value = Math.min(maxHeight.value, Math.max(120, value));
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => mapRef.value?.resize());
    }
    function move(event) {
        if (event.pointerId !== activePointer || !container.value) return;
        const scale = getScale();
        update((container.value.getBoundingClientRect().bottom - event.clientY) / scale);
    }
    function stop(event) {
        if (event && event.pointerId !== activePointer) return;
        window.removeEventListener('pointermove', move);
        window.removeEventListener('pointerup', stop);
        window.removeEventListener('pointercancel', stop);
        if (handle?.hasPointerCapture?.(activePointer)) handle.releasePointerCapture(activePointer);
        activePointer = null; handle = null;
    }
    function startResize(event) {
        if (event.button !== 0) return;
        event.preventDefault(); stop();
        activePointer = event.pointerId; handle = event.currentTarget;
        handle.setPointerCapture?.(activePointer);
        window.addEventListener('pointermove', move);
        window.addEventListener('pointerup', stop);
        window.addEventListener('pointercancel', stop);
    }
    onMounted(() => {
        observer = new ResizeObserver(() => update(bottomHeight.value));
        if (container.value) observer.observe(container.value);
        update(bottomHeight.value);
    });
    onBeforeUnmount(() => { stop(); observer?.disconnect(); cancelAnimationFrame(frame); });
    return {
        bottomHeight,
        maxHeight,
        startResize,
        resizeBottom: delta => update(bottomHeight.value + delta),
        setBottomHeight: value => update(value)
    };
}
