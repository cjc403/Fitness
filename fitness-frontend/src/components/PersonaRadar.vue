<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  value: number
  active: number
  sticky: number
  fulfillment: number
  risk: number
}>()

const SIZE = 260
const CX = SIZE / 2
const CY = SIZE / 2
const R = 84

/** 五个维度：风险换算成"安全性"，这样所有轴都是"越外越好"，看图的直觉不会拧。 */
const axes = computed(() => [
  { key: '价值', value: props.value, color: '#2768ff' },
  { key: '活跃', value: props.active, color: '#20ad7d' },
  { key: '粘性', value: props.sticky, color: '#8452d6' },
  { key: '履约', value: props.fulfillment, color: '#f38335' },
  { key: '安全', value: Math.max(0, 100 - props.risk), color: '#12a3b8' }
])

function point(index: number, ratio: number) {
  const angle = (-90 + index * 72) * Math.PI / 180
  const r = R * Math.max(0, Math.min(1, ratio))
  return [CX + r * Math.cos(angle), CY + r * Math.sin(angle)] as const
}

const rings = [0.2, 0.4, 0.6, 0.8, 1]
const spokes = computed(() => axes.value.map((_, i) => point(i, 1)))
const polygon = computed(() => axes.value.map((a, i) => point(i, a.value / 100).join(',')).join(' '))
const labels = computed(() =>
  axes.value.map((a, i) => {
    const [x, y] = point(i, 1.28)
    return { ...a, x, y }
  })
)
</script>

<template>
  <svg :viewBox="`0 0 ${SIZE} ${SIZE}`" class="persona-radar" role="img" aria-label="会员画像五维雷达图">
    <defs>
      <linearGradient id="personaRadarFill" x1="0" y1="0" x2="0" y2="1">
        <stop offset="0%" stop-color="#2768ff" stop-opacity="0.42" />
        <stop offset="100%" stop-color="#6aa8ff" stop-opacity="0.16" />
      </linearGradient>
    </defs>

    <polygon v-for="r in rings" :key="r"
             :points="axes.map((_, i) => point(i, r).join(',')).join(' ')"
             fill="none" stroke="#dbe6f5" stroke-width="1" />

    <line v-for="(p, i) in spokes" :key="'s' + i"
          :x1="CX" :y1="CY" :x2="p[0]" :y2="p[1]" stroke="#e8eef8" stroke-width="1" />

    <polygon :points="polygon" fill="url(#personaRadarFill)" stroke="#2768ff" stroke-width="2" stroke-linejoin="round" />

    <circle v-for="(a, i) in axes" :key="'p' + i"
            :cx="point(i, a.value / 100)[0]" :cy="point(i, a.value / 100)[1]"
            r="3.4" :fill="a.color" stroke="#fff" stroke-width="1.4" />

    <text v-for="(l, i) in labels" :key="'t' + i"
          :x="l.x" :y="l.y" text-anchor="middle" dominant-baseline="middle"
          class="radar-label">{{ l.key }} {{ l.value }}</text>
  </svg>
</template>

<style scoped>
.persona-radar {
  width: 100%;
  max-width: 300px;
  display: block;
  margin: 0 auto;
}
.radar-label {
  font-size: 11px;
  font-weight: 700;
  fill: #4a5568;
}
</style>
