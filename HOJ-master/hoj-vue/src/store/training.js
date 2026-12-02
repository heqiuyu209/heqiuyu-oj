import api from '@/common/api'
import {  TRAINING_TYPE } from '@/common/constants'
const state = {
  intoAccess: false,
  accessReason: null,
  requestId: 0,
  training: {
    auth: TRAINING_TYPE.Public.name,
    rankShowName:'username',
    gid:null
  },
  trainingProblemList: [],
  itemVisible: {
    table: true,
    chart: true,
  },
  groupTrainingAuth: 0,
}

const getters = {
  isTrainingAdmin: (state, getters, _, rootGetters) => {
    return rootGetters.isAuthenticated &&
      (state.training.author === rootGetters.userInfo.username || rootGetters.isSuperAdmin || state.groupTrainingAuth == 5)
  },
  trainingMenuDisabled: (state) => !state.intoAccess,
  isPrivateTraining: (state, getters) => {
    return state.training.auth === TRAINING_TYPE.Private.name
  },
  trainingPasswordFormVisible: (state) => state.accessReason === 'PASSWORD_REQUIRED'
}

const mutations = {
  changeTraining (state, payload) {
    state.training = payload.training
  },
  changeTrainingItemVisible(state, payload) {
    state.itemVisible = {...state.itemVisible, ...payload}
  },

  changeTrainingProblemList(state, payload) {
    state.trainingProblemList = payload.trainingProblemList;
  },
  trainingIntoAccess(state, payload) {
    state.intoAccess = payload.intoAccess
    state.accessReason = payload.reason || null
  },
  changeGroupTrainingAuth(state, payload) {
    state.groupTrainingAuth = payload.groupTrainingAuth
  },
  clearTraining (state) {
    state.requestId++
    state.training = {}
    state.trainingProblemList = []
    state.intoAccess = false
    state.accessReason = null
    state.itemVisible = {
      table: true,
      chart: true,
      realName: false
    }
    state.groupTrainingAuth = 0
  }
}

function isCurrentTraining(state, rootState, trainingId, requestId) {
  return state.requestId === requestId && rootState.route.params.trainingID === trainingId
}

const actions = {
  async getTraining ({commit, state, rootState, dispatch}) {
    const trainingId = rootState.route.params.trainingID
    commit('clearTraining')
    const requestId = state.requestId
    const res = await api.getTraining(trainingId)
    if (!isCurrentTraining(state, rootState, trainingId, requestId)) return null

    const training = res.data.data
    commit('changeTraining', {training})
    if (training.gid) {
      dispatch('getGroupTrainingAuth', {gid: training.gid}).catch(() => {})
    }
    if (training.auth === TRAINING_TYPE.Private.name) {
      await dispatch('getTrainingAccess')
    } else {
      commit('trainingIntoAccess', {intoAccess: true})
    }
    return isCurrentTraining(state, rootState, trainingId, requestId) ? res : null
  },
  async getTrainingProblemList ({commit, state, rootState}) {
    const trainingId = rootState.route.params.trainingID
    const requestId = state.requestId
    try {
      const res = await api.getTrainingProblemList(trainingId)
      if (isCurrentTraining(state, rootState, trainingId, requestId)) {
        commit('changeTrainingProblemList', {trainingProblemList: res.data.data})
      }
      return res
    } catch (err) {
      if (isCurrentTraining(state, rootState, trainingId, requestId)) {
        commit('changeTrainingProblemList', {trainingProblemList: []})
      }
      throw err
    }
  },
  async getTrainingAccess ({commit, state, rootState}) {
    const trainingId = rootState.route.params.trainingID
    const requestId = state.requestId
    const res = await api.getTrainingAccess(trainingId)
    if (!isCurrentTraining(state, rootState, trainingId, requestId)) return null
    const {access, reason} = res.data.data
    commit('trainingIntoAccess', {intoAccess: access, reason})
    return res
  },
  async getGroupTrainingAuth ({commit, state, rootState}, {gid}) {
    const trainingId = rootState.route.params.trainingID
    const requestId = state.requestId
    const res = await api.getGroupAuth(gid)
    if (isCurrentTraining(state, rootState, trainingId, requestId)) {
      commit('changeGroupTrainingAuth', {groupTrainingAuth: res.data.data})
    }
    return res
  }
}

export default {
  state,
  mutations,
  getters,
  actions
}
