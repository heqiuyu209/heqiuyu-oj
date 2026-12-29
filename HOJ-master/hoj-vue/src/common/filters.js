import moment from 'moment'
import utils from './utils'
import time from './time'
import {PROBLEM_LEVEL} from './constants'

// 友好显示时间
function fromNow (time) {
  return moment(time).fromNow()
}

function parseRole(num){
  if(num==1000){
    return '超级管理员'
  }else if(num==1001){
    return '管理员 / 教练'
  }else if(num==1002){
    return '普通用户'
  }else if(num==1003){
    return '普通用户（禁提交）'
  }else if(num==1004){
    return '普通用户（禁讨论）'
  }else if(num==1005){
    return '普通用户（禁言）'
  }else if(num==1006){
    return '普通用户（禁提交 / 禁讨论）'
  }else if(num==1007){
    return '普通用户（禁提交 / 禁言）'
  }else if(num==1008){
    return '教师 / 出题人'
  }
}
function parseContestType(num){
  if(num==0){
    return 'ACM'
  }else if(num==1){
    return 'OI'
  }
}

function parseProblemLevel(num){
  return PROBLEM_LEVEL[num].name;
}

export default {
  submissionMemory: utils.submissionMemoryFormat,
  submissionTime: utils.submissionTimeFormat,
  localtime: time.utcToLocal,
  fromNow: fromNow,
  parseContestType:parseContestType,
  parseRole:parseRole,
  parseProblemLevel:parseProblemLevel,
}
