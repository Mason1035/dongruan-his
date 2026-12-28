<script setup lang="ts">
const name = defineModel<string>('name', { required: true })
const gender = defineModel<string>('gender', { required: true })
const age = defineModel<number | ''>('age', { required: true })
const card = defineModel<string>('card', { required: true })
const repeat = defineModel<boolean>('repeat', { required: true })
</script>
<template>
  <section class="identity-input">
    <div class="patient-type">
      <button type="button" :aria-pressed="!repeat" @click="repeat = false">
        <I name="UserRound" :size="15" />初诊建卡
      </button>
      <button type="button" :aria-pressed="repeat" @click="repeat = true">
        <I name="CreditCard" :size="16" />持卡复诊
      </button>
    </div>
    <div class="row-fields" :class="{ repeat }">
      <label v-if="repeat"
        >就诊卡号<input
          v-model.trim="card"
          type="text"
          inputmode="numeric"
          pattern="[1-9][0-9]{0,14}"
          maxlength="15"
          autocomplete="off"
          required
          placeholder="原就诊卡上的数字"
      /></label>
      <label
        >患者姓名<input
          v-model.trim="name"
          maxlength="30"
          required
          autocomplete="off"
          :placeholder="repeat ? '请填写原卡姓名' : '请输入虚构姓名'"
      /></label>
      <template v-if="!repeat">
        <label
          >性别<select v-model="gender">
            <option>女</option>
            <option>男</option>
          </select></label
        >
        <label
          >年龄（岁）<input type="number" min="0" max="120" v-model.number="age" required placeholder="0–120"
        /></label>
      </template>
    </div>
    <p class="hint" v-if="repeat">核对卡号与姓名后沿用原就诊卡和取卡码，可查看同卡历史记录。</p>
  </section>
</template>
<style scoped>
.identity-input {
  display: grid;
  gap: 12px;
}
.patient-type {
  display: flex;
  align-items: center;
  gap: 3px;
  background: var(--paper);
  border-radius: 10px;
  padding: 4px;
  width: fit-content;
}
.patient-type button {
  padding: 7px 12px;
  font-weight: 500;
  font-size: 13px;
  border-radius: 7px;
  min-height: 31px;
  color: var(--mid);
}
.patient-type button[aria-pressed='true'] {
  color: var(--teal-dark);
  background: var(--night-surface, #fff);
  box-shadow: 0 1px 4px #122c4218;
}
.row-fields.repeat {
  grid-template-columns: 1fr 1fr;
}
@media (max-width: 450px) {
  .row-fields.repeat {
    grid-template-columns: 1fr;
  }
  .row-fields.repeat label {
    grid-column: 1;
  }
}
</style>
