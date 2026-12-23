import { unstable_readConfig } from "wrangler";
import type { Provider } from "../src/providers.ts";
/** The real list, so tests check what is deployed. */
export const providers = (unstable_readConfig({ config: "wrangler.jsonc" }).vars as unknown as { PROVIDERS: Provider[] }).PROVIDERS;
