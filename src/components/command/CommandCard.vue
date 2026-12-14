<script setup>
defineProps({
    title: { type: String, required: true },
    cardClass: { type: String, default: '' }
});
</script>

<template>
    <section class="cm-card" :class="cardClass">
        <i class="cm-corner cm-tl" aria-hidden="true"></i>
        <i class="cm-corner cm-tr" aria-hidden="true"></i>
        <i class="cm-corner cm-bl" aria-hidden="true"></i>
        <i class="cm-corner cm-br" aria-hidden="true"></i>

        <header class="cm-card-head">
            <div class="cm-card-title">
                <svg class="cm-title-bars" viewBox="0 0 18 16" aria-hidden="true">
                    <rect x="1" y="9" width="3.5" height="6" rx="1" />
                    <rect x="7" y="5" width="3.5" height="10" rx="1" />
                    <rect x="13" y="1" width="3.5" height="14" rx="1" />
                </svg>
                <h2>{{ title }}</h2>
            </div>
            <div class="cm-card-extra">
                <slot name="extra" />
            </div>
        </header>

        <div class="cm-card-body">
            <slot />
        </div>
    </section>
</template>
