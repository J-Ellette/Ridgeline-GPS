import { dispatch } from "./dispatch.mjs";

export default {
  async scheduled(_event, env) {
    const result=await dispatch(env.GUARDIAN_DB,{mode:env.GUARDIAN_DISPATCH_MODE,
      project:env.GUARDIAN_FCM_PROJECT,auth:env.GUARDIAN_FCM_AUTH});
    console.log("Guardian dispatch",JSON.stringify(result));
  },
  fetch() { return new Response("Not found",{status:404}); },
};
