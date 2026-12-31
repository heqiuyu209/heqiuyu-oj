import api from '@/common/api'
import { mapGetters, mapState } from 'vuex'
import { CONTEST_STATUS, buildContestRankConcernedKey } from '@/common/constants'
import storage from '@/common/storage';
import { responseData } from '@/common/objective';
import ContestUpsolveMarks from '@/components/oj/contest/ContestUpsolveMarks.vue';
import ContestRatingBanner from '@/components/oj/contest/ContestRatingBanner.vue';
import { publicDisplayName, userHomeRoute } from '@/common/displayName';
export default {
  components: { ContestUpsolveMarks, ContestRatingBanner },
  data () {
    return {
      rankRequestGeneration: 0,
      showRatingPrediction: true,
      showRealNameCol: true,
      includeGhost: true,
      ratingPrediction: null,
      ratingPredictLoading: false,
      ratingPredictGeneration: 0,
    }
  },
  methods: {
    initConcernedList(){
      let key = buildContestRankConcernedKey(this.$route.params.contestID);
      this.concernedList = storage.get(key) || [];
    },
    getContestRankData (page = 1, refresh = false) {
      const generation = ++this.rankRequestGeneration
      if (this.showChart && !refresh && this.$refs.chart) {
        this.$refs.chart.showLoading({maskColor: 'rgba(250, 250, 250, 0.8)'})
      }
      let data = {
        currentPage:page,
        limit: this.limit,
        cid: this.$route.params.contestID,
        forceRefresh: this.forceUpdate ? true: false,
        removeStar: !this.showStarUser,
        concernedList:this.concernedList,
        keyword: this.keyword == null? null: this.keyword.trim(),
        containsEnd: this.isContainsAfterContestJudge,
        includeGhost: this.includeGhost !== false,
      }
      const current = () => generation === this.rankRequestGeneration && String(this.$route.params.contestID) === String(data.cid)
      return api.getContestRank(data).then(res => {
        if (!current()) return
        if (this.showChart && !refresh && this.$refs.chart) {
          this.$refs.chart.hideLoading()
        }
        this.total = res.data.data.total
        if (page === 1) {
          this.applyToChart(res.data.data.records.filter(row => !row.upsolveOnly))
        }
        this.applyToTable(res.data.data.records)
        this.loadRatingPrediction(res.data.data.records)
      }, () => {
        if (current() && this.showChart && !refresh && this.$refs.chart) this.$refs.chart.hideLoading()
      })
    },
    handleAutoRefresh (status) {
      if (status == true) {
        this.refreshFunc = setInterval(() => {
          this.$store.dispatch('getContestProblems');
          this.getContestRankData(this.page, true);
        }, 10000)
      } else {
        clearInterval(this.refreshFunc)
      }
    },
    updateConcernedList(uid, isConcerned){
      if(isConcerned){
        this.concernedList.push(uid);
      }else{
        var index = this.concernedList.indexOf(uid);
        if (index > -1) {
        this.concernedList.splice(index, 1);
        }
      }
      let key = buildContestRankConcernedKey(this.contestID);
      storage.set(key, this.concernedList);
      this.getContestRankData(this.page, true);
    },
    getRankShowName(rankShowName, username, row){
      if (row && row.isGhost) {
        return row.nickname || row.username || rankShowName || username;
      }
      const mode = this.contest && this.contest.rankShowName;
      if (mode === 'realname') {
        const trimmed = rankShowName == null ? '' : String(rankShowName).trim();
        if (trimmed) return trimmed;
      }
      if (mode === 'nickname') {
        const trimmed = rankShowName == null ? '' : String(rankShowName).trim();
        if (trimmed) return trimmed;
      }
      if (row) {
        return publicDisplayName({ nickname: row.nickname, username: row.username || username });
      }
      return publicDisplayName(rankShowName || username);
    },
    getUserHomeRoute(uid, username) {
      return userHomeRoute({ uid, username });
    },
    onRatingPredictionToggle(val) {
      if (val) {
        this.loadRatingPrediction(this.dataRank || []);
      } else {
        this.ratingPredictGeneration++;
        this.ratingPrediction = null;
      }
      this.$nextTick(() => {
        const table = this.$refs.ACMContestRank || this.$refs.OIContestRank;
        if (table && table.refreshColumn) table.refreshColumn();
      });
    },
    async loadRatingPrediction(records = []) {
      const cid = this.$route.params.contestID;
      if (!cid || !this.isRatedContest || !this.showRatingPrediction || !this.isAuthenticated) {
        this.ratingPrediction = null;
        return;
      }
      const uids = Array.from(new Set(
        (records || [])
          .filter(row => row && row.uid && !row.upsolveOnly && row.rank !== -1)
          .map(row => row.uid)
      ));
      const generation = ++this.ratingPredictGeneration;
      this.ratingPredictLoading = true;
      try {
        const res = await api.getContestRatingPrediction(cid, {
          forceRefresh: !!this.forceUpdate,
          uids: uids.join(','),
        });
        const data = responseData(res);
        if (generation === this.ratingPredictGeneration && String(this.$route.params.contestID) === String(cid)) {
          this.ratingPrediction = data;
        }
      } catch (_) {
        if (generation === this.ratingPredictGeneration) {
          this.ratingPrediction = null;
        }
      } finally {
        if (generation === this.ratingPredictGeneration) {
          this.ratingPredictLoading = false;
        }
      }
    },
    predictionFor(uid) {
      if (!uid || !this.ratingPrediction || !this.ratingPrediction.items) return null;
      return this.ratingPrediction.items[uid] || null;
    },
    signedDelta(delta) {
      return delta > 0 ? '+' + delta : String(delta);
    },
    isProblemColumn(property) {
      return Array.isArray(this.contestProblems)
        && this.contestProblems.some((p) => p && p.displayId === property);
    },
  },
  computed: {
    ...mapGetters(['isContestAdmin','userInfo', 'isAuthenticated', "isContainsAfterContestJudge"]),
    isRatedContest () {
      const c = this.contest;
      return Boolean(c && c.rated && c.gid == null);
    },
    ...mapState({
      'contest': state => state.contest.contest,
      'contestProblems': state => state.contest.contestProblems
    }),
    showChart: {
      get () {
        return this.$store.state.contest.itemVisible.chart
      },
      set (value) {
        this.$store.commit('changeContestItemVisible', {chart: value})
      }
    },
    showStarUser:{
      get () {
        return !this.$store.state.contest.removeStar
      },
      set (value) {
        this.$store.commit('changeRankRemoveStar', {value: !value})
      }
    },
    showTable: {
      get () {
        return this.$store.state.contest.itemVisible.table
      },
      set (value) {
        this.$store.commit('changeContestItemVisible', {table: value})
      }
    },
    forceUpdate: {
      get () {
        return this.$store.state.contest.forceUpdate
      },
      set (value) {
        this.$store.commit('changeRankForceUpdate', {value: value})
      }
    },
    concernedList:{
      get () {
        return this.$store.state.contest.concernedList
      },
      set (value) {
        this.$store.commit('changeConcernedList', {value: value})
      }
    },
    refreshDisabled () {
      return this.contest.status == CONTEST_STATUS.ENDED
    }
  },
  watch: {
    'contest.rankShowName': {
      immediate: true,
      handler(val) {
        this.showRealNameCol = val !== 'realname';
      },
    },
    isRatedContest(val) {
      if (val && this.showRatingPrediction && this.isAuthenticated && Array.isArray(this.dataRank) && this.dataRank.length && !this.ratingPrediction) {
        this.loadRatingPrediction(this.dataRank);
      }
    },
  },
  beforeDestroy () {
    this.rankRequestGeneration++
    this.ratingPredictGeneration++
    clearInterval(this.refreshFunc)
  }
}
