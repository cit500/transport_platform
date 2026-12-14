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
